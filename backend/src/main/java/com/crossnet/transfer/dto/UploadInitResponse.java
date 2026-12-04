package com.crossnet.transfer.dto;

import com.crossnet.transfer.entity.UploadStatus;

import java.util.List;

public record UploadInitResponse(
        Long taskId,
        int chunkSize,
        int totalChunks,
        long fileSize,
        UploadStatus uploadStatus,
        List<Integer> uploadedChunks) {
}