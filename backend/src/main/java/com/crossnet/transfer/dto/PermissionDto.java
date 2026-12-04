package com.crossnet.transfer.dto;

import com.crossnet.transfer.entity.SysPermission;

public record PermissionDto(String code, String name, String groupName) {

    public static PermissionDto from(SysPermission permission) {
        return new PermissionDto(permission.getCode(), permission.getName(), permission.getGroupName());
    }
}