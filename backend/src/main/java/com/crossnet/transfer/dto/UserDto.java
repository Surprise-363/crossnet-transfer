package com.crossnet.transfer.dto;

import com.crossnet.transfer.entity.SysPermission;
import com.crossnet.transfer.entity.SysRole;
import com.crossnet.transfer.entity.SysZone;
import com.crossnet.transfer.entity.User;

import java.time.Instant;
import java.util.List;

public record UserDto(
        Long id,
        String username,
        String displayName,
        String email,
        String roleCode,
        String roleName,
        String zoneCode,
        String zoneName,
        List<String> permissions,
        boolean enabled,
        Instant createdAt) {

    public static UserDto from(User user) {
        SysRole role = user.getRole();
        SysZone zone = user.getZone();
        return new UserDto(
                user.getId(),
                user.getUsername(),
                user.getDisplayName(),
                user.getEmail(),
                role == null ? null : role.getCode(),
                role == null ? null : role.getName(),
                zone == null ? null : zone.getCode(),
                zone == null ? null : zone.getName(),
                role == null ? List.of() : role.getPermissions().stream()
                        .map(SysPermission::getCode).sorted().toList(),
                user.isEnabled(),
                user.getCreatedAt());
    }
}