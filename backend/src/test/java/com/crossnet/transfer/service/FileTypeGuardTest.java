package com.crossnet.transfer.service;

import com.crossnet.transfer.common.ApiException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FileTypeGuardTest {

    private final FileTypeGuard guard = new FileTypeGuard("exe,bat,jar");

    @Test
    void rejectsBlockedExtensionCaseInsensitively() {
        ApiException error = assertThrows(ApiException.class, () -> guard.assertExtensionAllowed("payload.EXE"));
        assertTrue(error.getMessage().contains(".exe"));
        guard.assertExtensionAllowed("report.pdf");
        guard.assertExtensionAllowed("no-extension");
    }

    @Test
    void extractsExtension() {
        assertEquals("pdf", FileTypeGuard.extensionOf("a.PDF"));
        assertEquals("tar", FileTypeGuard.extensionOf("a.tar"));
        assertNull(FileTypeGuard.extensionOf("README"));
        assertNull(FileTypeGuard.extensionOf("trailing."));
        assertNull(FileTypeGuard.extensionOf(null));
    }

    @Test
    void detectsRealMimeTypeFromContent(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("payload.bin");
        Files.write(file, "hello crossnet".getBytes(StandardCharsets.UTF_8));
        String mime = guard.detect(file);
        assertFalse(mime.isBlank());
        assertTrue(mime.startsWith("text/plain"), "detected=" + mime);
    }

    @Test
    void identifiesDangerousMimeTypes() {
        assertTrue(guard.isDangerous("application/x-dosexec"));
        assertTrue(guard.isDangerous("application/x-msdownload"));
        assertFalse(guard.isDangerous("application/pdf"));
        assertFalse(guard.isDangerous(null));
    }
}