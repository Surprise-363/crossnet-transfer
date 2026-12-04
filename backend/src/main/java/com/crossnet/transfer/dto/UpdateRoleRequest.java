package com.crossnet.transfer.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

public record UpdateRoleRequest(
        @NotBlank(message = "角色名称不能为空")
        @Size(max = 50, message = "角色名称过长")
        String name,

        @Size(max = 200, message = "描述过长")
        String description,

        Boolean enabled,

        List<String> permissionCodes) {
}