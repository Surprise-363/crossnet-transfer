package com.crossnet.transfer.dto;

public record ChunkUploadResponse(
        int uploadedChunkCount,
        int totalChunks,
        long uploadedBytes) {
}