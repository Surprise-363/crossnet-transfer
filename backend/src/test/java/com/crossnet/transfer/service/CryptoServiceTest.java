package com.crossnet.transfer.service;

import com.crossnet.transfer.common.ApiException;
import com.crossnet.transfer.entity.TransferTask;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Base64;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

/**
 * CryptoService 单元测试：加解密往返、GCM 篡改失败、错误 KEK、Range skip、decryptTo/decryptToTemp。
 */
class CryptoServiceTest {

    private static final String KEK_BASE64 = Base64.getEncoder()
            .encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));
    private static final String OTHER_KEK_BASE64 = Base64.getEncoder()
            .encodeToString("fedcba9876543210fedcba9876543210".getBytes(StandardCharsets.UTF_8));

    @TempDir
    Path tempDir;

    @Test
    void encryptDecryptRoundTrip() throws Exception {
        CryptoService crypto = service(KEK_BASE64);
        byte[] content = randomBytes(2 * 1024 * 1024 + 333);
        Path plain = write("plain.bin", content);
        Path encrypted = tempDir.resolve("payload.enc");

        CryptoService.EncryptedFile info = crypto.encryptFile(plain, encrypted);

        assertTrue(Files.isRegularFile(encrypted));
        assertEquals(1, info.keyVersion());
        assertEquals(12, Base64.getDecoder().decode(info.ivBase64()).length);
        // wrappedKey = wrapIv(12) + 包裹后的 DEK(32) + GCM tag(16)
        assertEquals(60, Base64.getDecoder().decode(info.wrappedKeyBase64()).length);
        // 密文不得包含明文特征字节（取明文中间一段 32 字节搜索）
        byte[] ciphertext = Files.readAllBytes(encrypted);
        byte[] marker = Arrays.copyOfRange(content, 700_000, 700_032);
        assertFalse(indexOf(ciphertext, marker) >= 0, "密文不应包含明文片段");

        try (InputStream in = crypto.openDecryptedStream(encrypted, info.wrappedKeyBase64(),
                info.ivBase64(), 0)) {
            assertArrayEquals(content, in.readAllBytes());
        }
    }

    @Test
    void tamperedCiphertextFailsGcmCheck() throws Exception {
        CryptoService crypto = service(KEK_BASE64);
        byte[] content = randomBytes(1024 * 1024 + 5);
        Path plain = write("plain.bin", content);
        Path encrypted = tempDir.resolve("payload.enc");
        CryptoService.EncryptedFile info = crypto.encryptFile(plain, encrypted);

        byte[] ciphertext = Files.readAllBytes(encrypted);
        int offset = 16 + 4 + 100; // header + ctLen + 帧内偏移
        ciphertext[offset] ^= 0x5A;
        Files.write(encrypted, ciphertext);

        try (InputStream in = crypto.openDecryptedStream(encrypted, info.wrappedKeyBase64(),
                info.ivBase64(), 0)) {
            IOException ex = assertThrows(IOException.class, in::readAllBytes);
            assertTrue(ex.getMessage().contains("解密"), ex.getMessage());
        }
    }

    @Test
    void wrongKekFailsWithoutLeakingKey() throws Exception {
        CryptoService crypto = service(KEK_BASE64);
        byte[] content = randomBytes(4096);
        Path plain = write("plain.bin", content);
        Path encrypted = tempDir.resolve("payload.enc");
        CryptoService.EncryptedFile info = crypto.encryptFile(plain, encrypted);

        CryptoService wrong = service(OTHER_KEK_BASE64);
        ApiException ex = assertThrows(ApiException.class, () -> wrong.openDecryptedStream(
                encrypted, info.wrappedKeyBase64(), info.ivBase64(), 0));
        assertFalse(ex.getMessage().contains(KEK_BASE64));
        assertFalse(ex.getMessage().toLowerCase().contains("dek"));
    }

    @Test
    void skipBytesReturnsExactSuffix() throws Exception {
        CryptoService crypto = service(KEK_BASE64);
        byte[] content = randomBytes(3 * 1024 * 1024 + 17);
        Path plain = write("plain.bin", content);
        Path encrypted = tempDir.resolve("payload.enc");
        CryptoService.EncryptedFile info = crypto.encryptFile(plain, encrypted);

        long skip = 1024 * 1024 + 777; // 跨帧边界
        try (InputStream in = crypto.openDecryptedStream(encrypted, info.wrappedKeyBase64(),
                info.ivBase64(), skip)) {
            assertArrayEquals(Arrays.copyOfRange(content, (int) skip, content.length), in.readAllBytes());
        }

        // 跳过整个文件返回空流
        try (InputStream in = crypto.openDecryptedStream(encrypted, info.wrappedKeyBase64(),
                info.ivBase64(), content.length)) {
            assertEquals(0, in.readAllBytes().length);
        }
    }

    @Test
    void emptyFileRoundTrip() throws Exception {
        CryptoService crypto = service(KEK_BASE64);
        Path plain = write("empty.bin", new byte[0]);
        Path encrypted = tempDir.resolve("empty.enc");
        CryptoService.EncryptedFile info = crypto.encryptFile(plain, encrypted);

        try (InputStream in = crypto.openDecryptedStream(encrypted, info.wrappedKeyBase64(),
                info.ivBase64(), 0)) {
            assertEquals(0, in.readAllBytes().length);
        }
    }

    @Test
    void decryptToAndDecryptToTemp() throws Exception {
        CryptoService crypto = service(KEK_BASE64);
        byte[] content = randomBytes(4096);
        Path plain = write("plain.bin", content);
        Path encrypted = tempDir.resolve("payload.enc");
        CryptoService.EncryptedFile info = crypto.encryptFile(plain, encrypted);

        TransferTask task = new TransferTask();
        task.setId(99L);
        task.setEncrypted(true);
        task.setEncryptionIv(info.ivBase64());
        task.setWrappedKey(info.wrappedKeyBase64());
        task.setKeyVersion(info.keyVersion());
        task.setReleasedPath(encrypted.toString());

        Path dest = tempDir.resolve("out.bin");
        crypto.decryptTo(encrypted, task, dest);
        assertArrayEquals(content, Files.readAllBytes(dest));

        Path temp = crypto.decryptToTemp(task, tempDir.resolve("tmp"));
        assertArrayEquals(content, Files.readAllBytes(temp));
        Files.deleteIfExists(temp);
    }

    @Test
    void decryptToRejectsPlaintextTask() {
        CryptoService crypto = service(KEK_BASE64);
        TransferTask task = new TransferTask();
        task.setEncrypted(false);
        ApiException ex = assertThrows(ApiException.class,
                () -> crypto.decryptTo(tempDir.resolve("missing.enc"), task, tempDir.resolve("out.bin")));
        assertTrue(ex.getMessage().contains("密钥信息") || ex.getMessage().contains("未加密"));
        assertNull(task.getWrappedKey());
    }

    private CryptoService service(String kek) {
        ConfigService config = Mockito.mock(ConfigService.class);
        when(config.getBoolean(ConfigService.CRYPTO_ENABLED)).thenReturn(true);
        when(config.getInt(ConfigService.CRYPTO_KEY_VERSION)).thenReturn(1);
        return new CryptoService(config, kek, "unit-test-jwt-secret");
    }

    private Path write(String name, byte[] content) throws IOException {
        Path path = tempDir.resolve(name);
        Files.write(path, content);
        return path;
    }

    private byte[] randomBytes(int length) {
        byte[] bytes = new byte[length];
        new Random(length).nextBytes(bytes);
        return bytes;
    }

    private int indexOf(byte[] haystack, byte[] needle) {
        outer:
        for (int i = 0; i <= haystack.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }
}