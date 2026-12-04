package com.crossnet.transfer.service;

import com.crossnet.transfer.common.ApiException;
import com.crossnet.transfer.entity.TransferTask;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StorageServiceTest {

    @TempDir
    Path tempDir;

    private StorageService storage;
    private TransferTask task;

    @BeforeEach
    void setUp() {
        storage = new StorageService(tempDir.toString());
        storage.init();
        task = new TransferTask();
        task.setId(1L);
        task.setTotalChunks(3);
        task.setChunkSize(4);
        task.setFileSize(10);
        task.setFileName("报告 v1.pdf");
    }

    @Test
    void expectedChunkSizeUsesFullChunksAndRemainder() {
        assertEquals(4, storage.expectedChunkSize(task, 0));
        assertEquals(4, storage.expectedChunkSize(task, 1));
        assertEquals(2, storage.expectedChunkSize(task, 2));
    }

    @Test
    void safeFileNameStripsPathsAndIllegalCharacters() {
        assertEquals("passwd", storage.safeFileName("../../etc/passwd"));
        assertEquals("a.txt", storage.safeFileName("C:\\temp\\a.txt"));
        assertEquals("a_b_c.txt", storage.safeFileName("a:b?c.txt"));
        assertEquals("file.bin", storage.safeFileName(".."));
        assertFalse(storage.safeFileName("x".repeat(500)).length() > 180);
    }

    @Test
    void mergeChunksConcatenatesInOrderAndComputesSha256() throws Exception {
        writeChunk(0, "AAAA");
        writeChunk(1, "BBBB");
        writeChunk(2, "CC");

        String sha = storage.mergeChunks(task);

        byte[] expected = "AAAABBBBCC".getBytes(StandardCharsets.UTF_8);
        assertEquals(sha256Hex(expected), sha);
        assertArrayEquals(expected, Files.readAllBytes(storage.payloadPath(1L)));
    }

    @Test
    void mergeChunksRejectsMissingChunk() throws Exception {
        writeChunk(0, "AAAA");
        ApiException error = assertThrows(ApiException.class, () -> storage.mergeChunks(task));
        assertTrue(error.getMessage().contains("缺失"));
        assertFalse(Files.exists(storage.payloadPath(1L)));
    }

    @Test
    void mergeChunksRejectsWrongChunkSize() throws Exception {
        writeChunk(0, "AAA");
        ApiException error = assertThrows(ApiException.class, () -> storage.mergeChunks(task));
        assertTrue(error.getMessage().contains("大小不正确"));
    }

    @Test
    void releaseTaskCopiesPayloadAndCleanupRemovesQuarantine() throws Exception {
        writeChunk(0, "AAAA");
        writeChunk(1, "BBBB");
        writeChunk(2, "CC");
        storage.mergeChunks(task);

        Path released = storage.releaseTask(task);

        assertTrue(Files.exists(released));
        assertArrayEquals(Files.readAllBytes(storage.payloadPath(1L)), Files.readAllBytes(released));
        assertEquals("报告 v1.pdf", released.getFileName().toString());

        storage.deleteQuarantine(1L);
        assertFalse(Files.exists(storage.quarantineDir(1L)));
        assertTrue(Files.exists(released));
    }

    private void writeChunk(int index, String text) throws IOException {
        Files.createDirectories(storage.chunksDir(1L));
        Files.write(storage.chunkPath(1L, index), text.getBytes(StandardCharsets.UTF_8));
    }

    private String sha256Hex(byte[] data) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
    }
}