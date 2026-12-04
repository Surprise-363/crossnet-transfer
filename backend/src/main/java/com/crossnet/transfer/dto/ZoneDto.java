package com.crossnet.transfer.dto;

import com.crossnet.transfer.entity.SysZone;

public record ZoneDto(
        Long id,
        String code,
        String name,
        String description,
        boolean builtin,
        boolean enabled) {

    public static ZoneDto from(SysZone zone) {
        return new ZoneDto(
                zone.getId(),
                zone.getCode(),
                zone.getName(),
                zone.getDescription(),
                zone.isBuiltin(),
                zone.isEnabled());
    }
}