package com.crossnet.transfer.dto;

import com.crossnet.transfer.entity.SysPermission;
import com.crossnet.transfer.entity.SysRole;

import java.util.List;

public record RoleDto(
        Long id,
        String code,
        String name,
        String description,
        boolean builtin,
        boolean enabled,
        List<String> permissions) {

    public static RoleDto from(SysRole role) {
        return new RoleDto(
                role.getId(),
                role.getCode(),
                role.getName(),
                role.getDescription(),
                role.isBuiltin(),
                role.isEnabled(),
                role.getPermissions().stream().map(SysPermission::getCode).sorted().toList());
    }
}