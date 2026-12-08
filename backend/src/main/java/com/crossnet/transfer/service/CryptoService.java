package com.crossnet.transfer.service;

import com.crossnet.transfer.common.ApiException;
import com.crossnet.transfer.entity.TransferTask;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.UUID;

/**
 * 文件静态加密（B1b）：AES-256-GCM，每文件随机 DEK，DEK 由 KEK（AES-GCM）包裹后落库。
 *
 * <p>密钥模型：KEK 只来自环境变量 {@code app.crypto.kek}（Base64 32 字节），不落库、不进管理端目录；
 * 未配置时按 SHA-256(JWT secret + ":crypto-kek") 派生开发默认 KEK 并记录警告。
 * 每个文件生成随机 32 字节 DEK 与随机 12 字节文件 IV；DEK 用 KEK 包裹，包裹结果
 * {@code Base64(wrapIv(12) || wrappedDek(48))} 存 {@code transfer_task.wrapped_key}，文件 IV 存
 * {@code encryption_iv}。销毁 wrappedKey 即 crypto-erase（密文不可再解出）。
 *
 * <p>文件格式（密文容器，仅含密文与认证头，不含明文内容）：
 * <pre>
 *   header: magic "CNF1"(4) | frameSize(4) | plainSize(8)
 *   frame : ctLen(4) | ciphertext+tag(ctLen)   // 每帧明文至多 frameSize；帧 nonce = 文件 IV XOR 帧序号
 * </pre>
 * 每帧以 header+帧序号 作为 AAD，帧序号写入 nonce，可防篡改、重排与截断。采用分帧是为在 GCM
 * 单帧解密必须整体缓冲的前提下保持流式、内存有界；Range 仍需从文件头逐帧解密并丢弃前 skip 字节。
 */
@Service
public class CryptoService {

    private static final Logger log = LoggerFactory.getLogger(CryptoService.class);

    /** 每帧明文大小（1 MiB）：解密时单帧缓冲，内存有界。 */
    static final int FRAME_SIZE = 1024 * 1024;
    private static final byte[] MAGIC = {'C', 'N', 'F', '1'};
    private static final int HEADER_LENGTH = 4 + 4 + 8;
    private static final int TAG_BITS = 128;
    private static final int TAG_LENGTH = TAG_BITS / 8;
    private static final int IV_LENGTH = 12;
    private static final int DEK_LENGTH = 32;
    private static final int WRAPPED_KEY_LENGTH = IV_LENGTH + DEK_LENGTH + TAG_LENGTH;
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final String DEV_KEK_CONTEXT = ":crypto-kek";

    private final ConfigService configService;
    private final byte[] kek;
    private final SecureRandom random = new SecureRandom();

    public CryptoService(ConfigService configService,
                         @Value("${app.crypto.kek:}") String kekBase64,
                         @Value("${app.jwt.secret}") String jwtSecret) {
        this.configService = configService;
        this.kek = resolveKek(kekBase64, jwtSecret);
    }

    /** 加密写入结果：文件 IV、KEK 包裹后的 DEK、当前密钥版本。 */
    public record EncryptedFile(String ivBase64, String wrappedKeyBase64, int keyVersion) {
    }

    private byte[] resolveKek(String kekBase64, String jwtSecret) {
        if (kekBase64 != null && !kekBase64.isBlank()) {
            byte[] decoded;
            try {
                decoded = Base64.getDecoder().decode(kekBase64.trim());
            } catch (IllegalArgumentException ex) {
                throw new IllegalStateException("app.crypto.kek 不是合法的 Base64 字符串");
            }
            if (decoded.length != DEK_LENGTH) {
                throw new IllegalStateException("app.crypto.kek 必须是 Base64 编码的 32 字节密钥");
            }
            return decoded;
        }
        log.warn("未配置 app.crypto.kek，使用开发默认 KEK（由 JWT secret 派生）；生产环境必须设置独立 KEK，"
                + "否则 JWT secret 变更或丢失将导致历史加密文件不可恢复");
        try {
            return MessageDigest.getInstance("SHA-256")
                    .digest((jwtSecret + DEV_KEK_CONTEXT).getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 not available", ex);
        }
    }

    /** 是否对新上传启用静态加密（运行时配置，关闭后新上传走明文兼容路径）。 */
    public boolean enabled() {
        return configService.getBoolean(ConfigService.CRYPTO_ENABLED);
    }

    /** 当前密钥版本（仅随文件记录，用于未来 KEK 轮换；当前只支持单 KEK）。 */
    public int currentKeyVersion() {
        return Math.max(1, configService.getInt(ConfigService.CRYPTO_KEY_VERSION));
    }

    /**
     * 加密 plain 到 encTarget：生成随机 DEK/文件 IV，分帧 AES-256-GCM 加密；返回 IV 与包裹后的 DEK。
     * 明文文件由调用方负责删除。
     */
    public EncryptedFile encryptFile(Path plain, Path encTarget) {
        if (plain == null || !Files.isRegularFile(plain)) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "待加密文件不存在");
        }
        byte[] dek = randomBytes(DEK_LENGTH);
        byte[] iv = randomBytes(IV_LENGTH);
        byte[] wrappedKey;
        try {
            wrappedKey = wrapDek(dek);
        } catch (GeneralSecurityException ex) {
            Arrays.fill(dek, (byte) 0);
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "文件密钥包裹失败");
        }
        try {
            encryptFrames(plain, encTarget, dek, iv);
        } catch (IOException ex) {
            deleteQuietly(encTarget);
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "文件加密失败: " + ex.getMessage());
        } finally {
            Arrays.fill(dek, (byte) 0);
        }
        return new EncryptedFile(Base64.getEncoder().encodeToString(iv),
                Base64.getEncoder().encodeToString(wrappedKey), currentKeyVersion());
    }

    /**
     * 打开解密流：解包 DEK 后逐帧解密，先读取并丢弃 skipBytes（Range 从头跳过）。
     * 篡改或 KEK 不匹配时抛 {@link IOException}（GCM 校验失败），错误信息不含密钥。
     */
    public InputStream openDecryptedStream(Path encFile, String wrappedKeyBase64, String ivBase64, long skipBytes) {
        if (skipBytes < 0) {
            throw new IllegalArgumentException("skipBytes 不能为负数");
        }
        if (encFile == null || !Files.isRegularFile(encFile)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "加密文件不存在或已被清理");
        }
        if (wrappedKeyBase64 == null || wrappedKeyBase64.isBlank()
                || ivBase64 == null || ivBase64.isBlank()) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "加密文件密钥信息缺失");
        }
        byte[] iv = decode(ivBase64);
        if (iv.length != IV_LENGTH) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "加密文件 IV 长度不正确");
        }
        byte[] dek = unwrapDek(wrappedKeyBase64);
        try {
            DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(encFile)));
            byte[] header = new byte[HEADER_LENGTH];
            try {
                in.readFully(header);
            } catch (EOFException ex) {
                in.close();
                throw damaged("密文头不完整");
            }
            if (!Arrays.equals(Arrays.copyOfRange(header, 0, 4), MAGIC)) {
                in.close();
                throw damaged("密文格式不正确");
            }
            int frameSize = readInt(header, 4);
            long plainSize = readLong(header, 8);
            if (frameSize <= 0 || frameSize > 64 * 1024 * 1024 || plainSize < 0) {
                in.close();
                throw damaged("密文头损坏");
            }
            if (skipBytes > plainSize) {
                in.close();
                throw ApiException.badRequest("跳过字节数超过明文长度");
            }
            if (skipBytes == plainSize) {
                in.close();
                Arrays.fill(dek, (byte) 0);
                return InputStream.nullInputStream();
            }
            return new FrameDecryptInputStream(in, header, frameSize, plainSize, dek, iv, skipBytes);
        } catch (IOException ex) {
            Arrays.fill(dek, (byte) 0);
            throw damaged("读取密文失败");
        } catch (RuntimeException ex) {
            Arrays.fill(dek, (byte) 0);
            throw ex;
        }
    }

    private ApiException damaged(String reason) {
        return new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "文件解密失败：" + reason);
    }

    /** 解密加密文件到 dest（供 B2 扫描/C 预览/临时文件复用）。 */
    public void decryptTo(Path encFile, TransferTask task, Path dest) {
        if (task == null || !task.isEncrypted()
                || task.getWrappedKey() == null || task.getEncryptionIv() == null) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "任务未加密或密钥信息缺失");
        }
        Path parent = dest.toAbsolutePath().getParent();
        try {
            if (parent != null) {
                Files.createDirectories(parent);
            }
            try (InputStream in = openDecryptedStream(encFile, task.getWrappedKey(), task.getEncryptionIv(), 0);
                 OutputStream out = Files.newOutputStream(dest, StandardOpenOption.CREATE,
                         StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
                in.transferTo(out);
            }
        } catch (IOException ex) {
            deleteQuietly(dest);
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "解密文件失败: " + safeMessage(ex));
        } catch (RuntimeException ex) {
            deleteQuietly(dest);
            throw ex;
        }
    }

    /**
     * 解密任务文件到 dir 下的临时文件（调用方负责删除）：优先 releasedPath，其次 quarantinePath。
     * 供后续扫描（B2）与预览（C）复用。
     */
    public Path decryptToTemp(TransferTask task, Path dir) {
        if (task == null) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "任务不存在");
        }
        Path source = resolveTaskFile(task);
        if (source == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, "加密文件不存在或已被清理");
        }
        try {
            Files.createDirectories(dir);
        } catch (IOException ex) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "无法创建临时目录");
        }
        Path dest = dir.resolve("task-" + task.getId() + "-" + UUID.randomUUID() + ".tmp");
        decryptTo(source, task, dest);
        return dest;
    }

    private Path resolveTaskFile(TransferTask task) {
        if (task.getReleasedPath() != null) {
            Path released = Path.of(task.getReleasedPath());
            if (Files.isRegularFile(released)) {
                return released;
            }
        }
        if (task.getQuarantinePath() != null) {
            Path quarantine = Path.of(task.getQuarantinePath());
            if (Files.isRegularFile(quarantine)) {
                return quarantine;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ 加解密细节

    private void encryptFrames(Path plain, Path encTarget, byte[] dek, byte[] iv) throws IOException {
        long plainSize = Files.size(plain);
        byte[] header = buildHeader(FRAME_SIZE, plainSize);
        Path parent = encTarget.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        try (InputStream in = new BufferedInputStream(Files.newInputStream(plain));
             DataOutputStream out = new DataOutputStream(new BufferedOutputStream(
                     Files.newOutputStream(encTarget, StandardOpenOption.CREATE,
                             StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)))) {
            out.write(header);
            byte[] buffer = new byte[FRAME_SIZE];
            long remaining = plainSize;
            int frameIndex = 0;
            while (remaining > 0) {
                int length = (int) Math.min(FRAME_SIZE, remaining);
                readFully(in, buffer, length, plainSize);
                byte[] ciphertext;
                try {
                    ciphertext = sealFrame(dek, frameNonce(iv, frameIndex), frameAad(header, frameIndex),
                            buffer, length);
                } catch (GeneralSecurityException ex) {
                    throw new IOException("加密帧失败", ex);
                }
                out.writeInt(ciphertext.length);
                out.write(ciphertext);
                remaining -= length;
                frameIndex++;
            }
            out.flush();
        }
    }

    private byte[] sealFrame(byte[] dek, byte[] nonce, byte[] aad, byte[] plain, int length)
            throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance(TRANSFORMATION);
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(dek, "AES"),
                new GCMParameterSpec(TAG_BITS, nonce));
        cipher.updateAAD(aad);
        return cipher.doFinal(plain, 0, length);
    }

    private byte[] openFrame(byte[] dek, byte[] nonce, byte[] aad, byte[] ciphertext)
            throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance(TRANSFORMATION);
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(dek, "AES"),
                new GCMParameterSpec(TAG_BITS, nonce));
        cipher.updateAAD(aad);
        return cipher.doFinal(ciphertext);
    }

    private byte[] wrapDek(byte[] dek) throws GeneralSecurityException {
        byte[] wrapIv = randomBytes(IV_LENGTH);
        Cipher cipher = Cipher.getInstance(TRANSFORMATION);
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(kek, "AES"),
                new GCMParameterSpec(TAG_BITS, wrapIv));
        byte[] wrapped = cipher.doFinal(dek);
        byte[] result = new byte[wrapIv.length + wrapped.length];
        System.arraycopy(wrapIv, 0, result, 0, wrapIv.length);
        System.arraycopy(wrapped, 0, result, wrapIv.length, wrapped.length);
        return result;
    }

    private byte[] unwrapDek(String wrappedKeyBase64) {
        byte[] raw;
        try {
            raw = Base64.getDecoder().decode(wrappedKeyBase64.trim());
        } catch (IllegalArgumentException ex) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "文件密钥信息格式错误");
        }
        if (raw.length != WRAPPED_KEY_LENGTH) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "文件密钥信息长度不正确");
        }
        byte[] wrapIv = Arrays.copyOfRange(raw, 0, IV_LENGTH);
        byte[] ciphertext = Arrays.copyOfRange(raw, IV_LENGTH, raw.length);
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(kek, "AES"),
                    new GCMParameterSpec(TAG_BITS, wrapIv));
            return cipher.doFinal(ciphertext);
        } catch (AEADBadTagException ex) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "文件密钥解包失败：KEK 不匹配或密钥已损坏");
        } catch (GeneralSecurityException ex) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "文件密钥解包失败");
        }
    }

    private byte[] buildHeader(int frameSize, long plainSize) {
        byte[] header = new byte[HEADER_LENGTH];
        System.arraycopy(MAGIC, 0, header, 0, MAGIC.length);
        writeInt(header, 4, frameSize);
        writeLong(header, 8, plainSize);
        return header;
    }

    private byte[] frameAad(byte[] header, int frameIndex) {
        byte[] aad = Arrays.copyOf(header, HEADER_LENGTH + 8);
        writeLong(aad, HEADER_LENGTH, frameIndex);
        return aad;
    }

    private byte[] frameNonce(byte[] iv, int frameIndex) {
        byte[] nonce = iv.clone();
        long counter = frameIndex;
        for (int i = 0; i < 8; i++) {
            nonce[IV_LENGTH - 1 - i] ^= (byte) ((counter >>> (8 * i)) & 0xFF);
        }
        return nonce;
    }

    private byte[] randomBytes(int length) {
        byte[] bytes = new byte[length];
        random.nextBytes(bytes);
        return bytes;
    }

    private byte[] decode(String base64) {
        try {
            return Base64.getDecoder().decode(base64.trim());
        } catch (IllegalArgumentException ex) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "加密文件元数据格式错误");
        }
    }

    private static void readFully(InputStream in, byte[] buffer, int length, long expectedTotal)
            throws IOException {
        int offset = 0;
        while (offset < length) {
            int read = in.read(buffer, offset, length - offset);
            if (read < 0) {
                throw new IOException("明文件长度与声明不一致（期望 " + expectedTotal + " 字节）");
            }
            offset += read;
        }
    }

    private static int readInt(byte[] bytes, int offset) {
        return ((bytes[offset] & 0xFF) << 24)
                | ((bytes[offset + 1] & 0xFF) << 16)
                | ((bytes[offset + 2] & 0xFF) << 8)
                | (bytes[offset + 3] & 0xFF);
    }

    private static long readLong(byte[] bytes, int offset) {
        long value = 0;
        for (int i = 0; i < 8; i++) {
            value = (value << 8) | (bytes[offset + i] & 0xFFL);
        }
        return value;
    }

    private static void writeInt(byte[] bytes, int offset, int value) {
        bytes[offset] = (byte) (value >>> 24);
        bytes[offset + 1] = (byte) (value >>> 16);
        bytes[offset + 2] = (byte) (value >>> 8);
        bytes[offset + 3] = (byte) value;
    }

    private static void writeLong(byte[] bytes, int offset, long value) {
        for (int i = 0; i < 8; i++) {
            bytes[offset + i] = (byte) (value >>> (8 * (7 - i)));
        }
    }

    private static String safeMessage(Exception ex) {
        String message = ex.getMessage();
        if (message == null || message.isBlank()) {
            return "数据校验失败";
        }
        // CipherInputStream 等实现可能在异常消息中附带底层算法细节，这里只返回通用描述。
        return message.contains("解密校验") || message.contains("密文") || message.contains("密钥")
                ? message : "数据校验失败";
    }

    private void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
        }
    }

    /** 逐帧解密流：内存只保留一个明文帧；GCM 标签校验失败时抛 IOException。 */
    private final class FrameDecryptInputStream extends InputStream {

        private final DataInputStream in;
        private final byte[] header;
        private final int frameSize;
        private final long plainSize;
        private final int totalFrames;
        private final byte[] dek;
        private final byte[] iv;
        private long skipRemaining;
        private int frameIndex;
        private long produced;
        private byte[] plainFrame = new byte[0];
        private int position;
        private boolean closed;

        FrameDecryptInputStream(DataInputStream in, byte[] header, int frameSize, long plainSize,
                                byte[] dek, byte[] iv, long skipBytes) {
            this.in = in;
            this.header = header;
            this.frameSize = frameSize;
            this.plainSize = plainSize;
            this.totalFrames = (int) ((plainSize + frameSize - 1) / frameSize);
            this.dek = dek;
            this.iv = iv;
            this.skipRemaining = skipBytes;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            int read = read(one, 0, 1);
            return read <= 0 ? -1 : one[0] & 0xFF;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            if (closed) {
                throw new IOException("流已关闭");
            }
            if (length == 0) {
                return 0;
            }
            while (position >= plainFrame.length) {
                if (!nextFrame()) {
                    return -1;
                }
            }
            int count = Math.min(length, plainFrame.length - position);
            System.arraycopy(plainFrame, position, buffer, offset, count);
            position += count;
            return count;
        }

        private boolean nextFrame() throws IOException {
            if (frameIndex >= totalFrames) {
                if (produced != plainSize) {
                    throw new IOException("文件解密失败：明文长度不一致");
                }
                return false;
            }
            int cipherLength;
            try {
                cipherLength = in.readInt();
            } catch (EOFException ex) {
                throw new IOException("文件解密失败：密文被截断", ex);
            }
            if (cipherLength <= TAG_LENGTH || cipherLength > frameSize + TAG_LENGTH) {
                throw new IOException("文件解密失败：密文帧损坏");
            }
            byte[] ciphertext = in.readNBytes(cipherLength);
            if (ciphertext.length != cipherLength) {
                throw new IOException("文件解密失败：密文被截断");
            }
            int expectedPlain = (int) Math.min(frameSize, plainSize - (long) frameIndex * frameSize);
            byte[] plain;
            try {
                plain = openFrame(dek, frameNonce(iv, frameIndex), frameAad(header, frameIndex), ciphertext);
            } catch (AEADBadTagException ex) {
                throw new IOException("文件解密校验失败：数据可能被篡改或密钥不匹配", ex);
            } catch (GeneralSecurityException ex) {
                throw new IOException("文件解密失败：数据校验异常", ex);
            }
            if (plain.length != expectedPlain) {
                throw new IOException("文件解密失败：明文帧长度不一致");
            }
            frameIndex++;
            produced += plain.length;
            plainFrame = plain;
            position = 0;
            if (skipRemaining > 0) {
                int skip = (int) Math.min(skipRemaining, plain.length);
                position = skip;
                skipRemaining -= skip;
            }
            return true;
        }

        @Override
        public void close() throws IOException {
            if (closed) {
                return;
            }
            closed = true;
            Arrays.fill(dek, (byte) 0);
            in.close();
        }
    }
}