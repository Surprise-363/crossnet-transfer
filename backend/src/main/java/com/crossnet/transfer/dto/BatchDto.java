package com.crossnet.transfer.dto;

import com.crossnet.transfer.entity.TaskStatus;

import java.time.Instant;
import java.util.List;

/**
 * 批量传输响应。status 为子任务聚合派生值（不落库）；children 为子任务 DTO（含详情所需字段）。
 */
public record BatchDto(
        Long id,
        String batchNo,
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
        int totalFiles,
        long totalSize,
        int completedUploads,
        Instant createdAt,
        List<TaskDto> children,
        BatchPermissionsDto permissions,
        String securityLevelCode,
        String securityLevelName) {
}