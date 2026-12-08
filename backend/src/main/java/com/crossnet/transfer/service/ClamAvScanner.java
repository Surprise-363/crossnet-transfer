package com.crossnet.transfer.service;

import com.crossnet.transfer.entity.ScanStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * ClamAV 扫描器：通过 clamd TCP 协议 INSTREAM 流式发送文件，读取结论。
 *
 * 协议：发送 "zINSTREAM\0"，随后每块为 4 字节大端长度 + 数据，最后发送 4 字节 0 结束；
 * clamd 返回 "stream: OK" / "stream: <签名> FOUND" / "... ERROR"。
 *
 * 运行参数全部来自 ConfigService（app.scan.clamav.*），默认关闭；关闭时返回 SKIPPED 且不发起连接。
 * 只读取有限长度的响应并截断摘要，绝不写日志/落库文件内容。
 */
@Service
public class ClamAvScanner implements VirusScanner {

    private static final Logger log = LoggerFactory.getLogger(ClamAvScanner.class);

    private static final int CHUNK = 64 * 1024;
    private static final int MAX_REPLY_BYTES = 4096;
    private static final String DEFAULT_HOST = "127.0.0.1";
    private static final int DEFAULT_PORT = 3310;
    private static final int DEFAULT_TIMEOUT_MS = 30000;

    private final ConfigService configService;

    public ClamAvScanner(ConfigService configService) {
        this.configService = configService;
    }

    @Override
    public ScanResult scan(Path payload) {
        if (!enabled()) {
            return ScanResult.skipped("病毒扫描未启用（app.scan.clamav.enabled=false）");
        }
        if (payload == null || !Files.isRegularFile(payload)) {
            return ScanResult.error("待扫描文件不存在");
        }
        String host = text(ConfigService.SCAN_CLAMAV_HOST, DEFAULT_HOST);
        int port = number(ConfigService.SCAN_CLAMAV_PORT, DEFAULT_PORT);
        int timeoutMs = number(ConfigService.SCAN_CLAMAV_TIMEOUT_MS, DEFAULT_TIMEOUT_MS);
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), timeoutMs);
            socket.setSoTimeout(timeoutMs);
            InputStream in = socket.getInputStream();
            OutputStream out = socket.getOutputStream();
            out.write("zINSTREAM\0".getBytes(StandardCharsets.US_ASCII));
            out.flush();
            try (InputStream file = Files.newInputStream(payload)) {
                byte[] buffer = new byte[CHUNK];
                int read;
                while ((read = file.read(buffer)) > 0) {
                    writeLength(out, read);
                    out.write(buffer, 0, read);
                }
            }
            writeLength(out, 0);
            out.flush();
            String reply = readReply(in);
            return interpret(reply);
        } catch (IOException ex) {
            log.warn("ClamAV 扫描失败（{}:{}）：{}", host, port, ex.getMessage());
            return ScanResult.error("病毒引擎不可用：" + ex.getMessage());
        }
    }

    /** 解析 clamd 响应；包级可见静态方法便于单测（无连接）。 */
    static ScanResult interpret(String reply) {
        String normalized = reply == null ? "" : reply.replace("\0", "").trim();
        if (normalized.isEmpty()) {
            return ScanResult.error("病毒引擎返回空响应");
        }
        String lower = normalized.toLowerCase(Locale.ROOT);
        if (lower.contains("found")) {
            String signature = normalized;
            int colon = signature.indexOf(':');
            if (colon >= 0) {
                signature = signature.substring(colon + 1);
            }
            signature = signature.replace("FOUND", "").trim();
            if (signature.isEmpty()) {
                signature = "未知签名";
            }
            return new ScanResult(ScanStatus.INFECTED, "命中病毒签名：" + signature);
        }
        if (lower.endsWith("ok")) {
            return ScanResult.clean("未发现病毒");
        }
        if (lower.contains("error")) {
            return ScanResult.error("病毒引擎错误：" + truncate(normalized, 300));
        }
        return ScanResult.error("无法识别的病毒引擎响应：" + truncate(normalized, 300));
    }

    private static String readReply(InputStream in) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        int value;
        while ((value = in.read()) != -1) {
            if (value == 0) {
                break;
            }
            if (buffer.size() >= MAX_REPLY_BYTES) {
                break;
            }
            buffer.write(value);
        }
        return buffer.toString(StandardCharsets.UTF_8);
    }

    private static void writeLength(OutputStream out, int length) throws IOException {
        out.write(new byte[]{
                (byte) (length >>> 24),
                (byte) (length >>> 16),
                (byte) (length >>> 8),
                (byte) length});
    }

    private boolean enabled() {
        return configService.getBoolean(ConfigService.SCAN_CLAMAV_ENABLED);
    }

    private String text(String key, String fallback) {
        String value = configService.get(key);
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    private int number(String key, int fallback) {
        int value = configService.getInt(key);
        return value <= 0 ? fallback : value;
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max) + "…";
    }
}