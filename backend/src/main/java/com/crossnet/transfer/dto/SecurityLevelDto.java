package com.crossnet.transfer.dto;

/**
 * 管理端密级配置。
 */
public record SecurityLevelDto(
        Long id,
        String code,
        String name,
        int sortOrder,
        String description,
        int retentionDays,
        boolean secureDelete,
        String defaultFlowCode,
        boolean enabled,
        boolean builtin) {
}