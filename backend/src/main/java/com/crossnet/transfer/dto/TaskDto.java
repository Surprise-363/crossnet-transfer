package com.crossnet.transfer.dto;

import com.crossnet.transfer.entity.TaskStatus;
import com.crossnet.transfer.entity.UploadStatus;

import java.time.Instant;

public record TaskDto(
        Long id,
        String taskNo,
        String title,
        String remark,
        Long senderId,
        String senderName,
        String senderZone,
        String senderZoneName,
        Long receiverId,
        String receiverName,
        String receiverZone,
        String receiverZoneName,
        TaskStatus status,
        String fileName,
        long fileSize,
        String fileSha256,
        String detectedMimeType,
        long chunkSize,
        int totalChunks,
        int uploadedChunks,
        UploadStatus uploadStatus,
        String reviewerName,
        Long assignedApproverId,
        String assignedApproverName,
        Instant approvalDueAt,
        String reviewComment,
        Instant expireAt,
        int maxDownloads,
        int downloadCount,
        Instant submittedAt,
        Instant reviewedAt,
        Instant transferredAt,
        Instant receivedAt,
        Instant createdAt,
        Instant updatedAt,
        String flowCode,
        String flowName,
        Integer currentNodeOrder,
        int totalNodes,
        String currentNodeName,
        Long batchId,
        Long dedupSourceTaskId,
        boolean dedup) {
}