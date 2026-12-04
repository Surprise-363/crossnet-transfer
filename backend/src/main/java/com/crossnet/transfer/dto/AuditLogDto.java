package com.crossnet.transfer.dto;

import com.crossnet.transfer.entity.AuditLog;

import java.time.Instant;

public record AuditLogDto(
        Long id,
        String username,
        String action,
        String targetType,
        Long targetId,
        String detail,
        String ip,
        Instant createdAt) {

    public static AuditLogDto from(AuditLog log) {
        return new AuditLogDto(
                log.getId(),
                log.getUsername(),
                log.getAction(),
                log.getTargetType(),
                log.getTargetId(),
                log.getDetail(),
                log.getIp(),
                log.getCreatedAt());
    }
}