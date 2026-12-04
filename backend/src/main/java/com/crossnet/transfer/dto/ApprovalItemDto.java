package com.crossnet.transfer.dto;

import com.crossnet.transfer.entity.ApprovalAction;

import java.time.Instant;

public record ApprovalItemDto(
        Long id,
        String approverName,
        ApprovalAction action,
        String comment,
        Instant createdAt) {
}