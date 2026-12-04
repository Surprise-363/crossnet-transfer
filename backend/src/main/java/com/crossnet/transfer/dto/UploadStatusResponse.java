package com.crossnet.transfer.dto;

import com.crossnet.transfer.entity.TaskStatus;
import com.crossnet.transfer.entity.UploadStatus;

import java.util.List;

public record UploadStatusResponse(
        Long taskId,
        int chunkSize,
        int totalChunks,
        int uploadedChunkCount,
        long uploadedBytes,
        long fileSize,
        UploadStatus uploadStatus,
        TaskStatus taskStatus,
        List<Integer> uploadedChunks) {
}