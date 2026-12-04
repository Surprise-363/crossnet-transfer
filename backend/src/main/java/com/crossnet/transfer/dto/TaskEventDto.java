package com.crossnet.transfer.dto;

import java.time.Instant;

public record TaskEventDto(
        Long id,
        String eventType,
        String actorName,
        String detail,
        Instant createdAt) {
}