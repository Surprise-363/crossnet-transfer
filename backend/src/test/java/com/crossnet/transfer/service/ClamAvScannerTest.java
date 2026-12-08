package com.crossnet.transfer.service;

import com.crossnet.transfer.entity.ScanStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * ClamAV 响应解析与 INSTREAM 交互单测：本地 ServerSocket 模拟 clamd 返回 OK / FOUND。
 */
class ClamAvScannerTest {

    private final ConfigService configService = mock(ConfigService.class);
    private ServerSocket clamd;
    private Path payload;

    @AfterEach
    void cleanup() throws Exception {
        if (clamd != null) {
            clamd.close();
        }
        if (payload != null) {
            Files.deleteIfExists(payload);
        }
    }

    private ClamAvScanner scanner(int port, boolean enabled) {
        when(configService.getBoolean(ConfigService.SCAN_CLAMAV_ENABLED)).thenReturn(enabled);
        when(configService.get(ConfigService.SCAN_CLAMAV_HOST)).thenReturn("127.0.0.1");
        when(configService.getInt(ConfigService.SCAN_CLAMAV_PORT)).thenReturn(port);
        when(configService.getInt(ConfigService.SCAN_CLAMAV_TIMEOUT_MS)).thenReturn(5000);
        return new ClamAvScanner(configService);
    }

    private Path payload() throws IOException {
        payload = Files.createTempFile("clamav-test-", ".bin");
        byte[] data = new byte[200_000];
        new Random(3).nextBytes(data);
        Files.write(payload, data);
        return payload;
    }

    /** 启动一个本地假 clamd：读完 INSTREAM 数据后按给定内容回复。 */
    private ServerSocket fakeClamd(String reply) throws IOException {
        ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        Thread thread = new Thread(() -> {
            try (Socket socket = server.accept()) {
                InputStream in = socket.getInputStream();
                in.readNBytes("zINSTREAM\0".length());
                while (true) {
                    byte[] lengthBytes = in.readNBytes(4);
                    if (lengthBytes.length < 4) {
                        break;
                    }
                    int length = ((lengthBytes[0] & 0xff) << 24) | ((lengthBytes[1] & 0xff) << 16)
                            | ((lengthBytes[2] & 0xff) << 8) | (lengthBytes[3] & 0xff);
                    if (length == 0) {
                        break;
                    }
                    in.readNBytes(length);
                }
                OutputStream out = socket.getOutputStream();
                out.write((reply + "\0").getBytes(StandardCharsets.UTF_8));
                out.flush();
            } catch (IOException ignored) {
            }
        });
        thread.setDaemon(true);
        thread.start();
        return server;
    }

    @Test
    void parsesCleanResponseOverInstream() throws Exception {
        clamd = fakeClamd("stream: OK");
        VirusScanner.ScanResult result = scanner(clamd.getLocalPort(), true).scan(payload());

        assertEquals(ScanStatus.CLEAN, result.status());
        assertTrue(result.detail().contains("未发现病毒"));
    }

    @Test
    void parsesInfectedResponseWithSignature() throws Exception {
        clamd = fakeClamd("stream: Eicar-Test-Signature FOUND");
        VirusScanner.ScanResult result = scanner(clamd.getLocalPort(), true).scan(payload());

        assertEquals(ScanStatus.INFECTED, result.status());
        assertTrue(result.infected());
        assertTrue(result.detail().contains("Eicar-Test-Signature"), result.detail());
    }

    @Test
    void disabledReturnsSkippedWithoutTouchingNetwork() {
        VirusScanner.ScanResult result = scanner(1, false).scan(Path.of("does-not-exist.bin"));

        assertEquals(ScanStatus.SKIPPED, result.status());
        assertTrue(result.detail().contains("未启用"));
    }

    @Test
    void connectionFailureReturnsError() throws Exception {
        int port;
        try (ServerSocket probe = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = probe.getLocalPort();
        }
        VirusScanner.ScanResult result = scanner(port, true).scan(payload());

        assertEquals(ScanStatus.ERROR, result.status());
    }

    @Test
    void interpretHandlesEngineErrorsAndEmptyResponses() {
        assertEquals(ScanStatus.ERROR, ClamAvScanner.interpret("INSTREAM size limit exceeded. ERROR").status());
        assertEquals(ScanStatus.ERROR, ClamAvScanner.interpret("").status());
        assertEquals(ScanStatus.ERROR, ClamAvScanner.interpret("weird reply").status());
        assertEquals(ScanStatus.CLEAN, ClamAvScanner.interpret("stream: OK\0").status());
        assertEquals(ScanStatus.INFECTED,
                ClamAvScanner.interpret("stream: Win.Test.EICAR_HDB-1 FOUND").status());
    }
}