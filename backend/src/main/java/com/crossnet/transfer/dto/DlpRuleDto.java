package com.crossnet.transfer.dto;

import java.time.Instant;

public record DlpRuleDto(
        Long id,
        String name,
        String pattern,
        String severity,
        String action,
        boolean enabled,
        String description,
        Instant createdAt,
        Instant updatedAt) {
}