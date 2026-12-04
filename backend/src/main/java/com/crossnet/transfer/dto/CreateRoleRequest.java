package com.crossnet.transfer.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

public record CreateRoleRequest(
        @NotBlank(message = "角色编码不能为空")
        @Pattern(regexp = "^[A-Za-z0-9_-]{2,50}$", message = "角色编码需为 2-50 位字母、数字、下划线或连字符")
        String code,

        @NotBlank(message = "角色名称不能为空")
        @Size(max = 50, message = "角色名称过长")
        String name,

        @Size(max = 200, message = "描述过长")
        String description,

        List<String> permissionCodes) {
}