package com.crossnet.transfer.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PreviewServiceTest {

    @Test
    void supportsPdfBitmapAndTextTypes() {
        assertTrue(PreviewService.isSupportedMime("application/pdf"));
        assertTrue(PreviewService.isSupportedMime("image/png"));
        assertTrue(PreviewService.isSupportedMime("image/jpeg"));
        assertTrue(PreviewService.isSupportedMime("image/gif"));
        assertTrue(PreviewService.isSupportedMime("image/webp"));
        assertTrue(PreviewService.isSupportedMime("image/bmp"));
        assertTrue(PreviewService.isSupportedMime("text/plain"));
        assertTrue(PreviewService.isSupportedMime("text/csv"));
        // text/* 一律按纯文本（text/plain）输出，HTML 不会以内联 HTML 渲染
        assertTrue(PreviewService.isSupportedMime("text/html"));
    }

    @Test
    void rejectsOfficeArchivesSvgAndBinary() {
        assertFalse(PreviewService.isSupportedMime("application/msword"));
        assertFalse(PreviewService.isSupportedMime(
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document"));
        assertFalse(PreviewService.isSupportedMime("application/zip"));
        assertFalse(PreviewService.isSupportedMime("application/octet-stream"));
        assertFalse(PreviewService.isSupportedMime("image/svg+xml"));
        assertFalse(PreviewService.isSupportedMime(null));
        assertFalse(PreviewService.isSupportedMime("  "));
    }

    @Test
    void normalizesCaseAndParameters() {
        assertEquals("text/plain", PreviewService.normalizeMime("Text/Plain; charset=UTF-8"));
        assertEquals("image/jpeg", PreviewService.normalizeMime("IMAGE/JPEG"));
        assertTrue(PreviewService.isSupportedMime("APPLICATION/PDF; charset=binary"));
    }
}