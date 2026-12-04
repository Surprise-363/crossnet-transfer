package com.crossnet.transfer.dto;

public record ConfigItemDto(
        String key,
        String group,
        String description,
        String value,
        String defaultValue,
        boolean overridden) {
}