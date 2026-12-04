package com.crossnet.transfer.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CreateUserRequest(
        @NotBlank(message = "用户名不能为空")
        @Pattern(regexp = "^[a-zA-Z0-9_.-]{3,50}$", message = "用户名需为 3-50 位字母、数字或 _ . -")
        String username,

        @NotBlank(message = "密码不能为空")
        @Size(min = 6, max = 64, message = "密码长度需为 6-64 位")
        String password,

        @NotBlank(message = "姓名不能为空")
        @Size(max = 50, message = "姓名过长")
        String displayName,

        @jakarta.validation.constraints.Email(message = "邮箱格式不正确")
        @Size(max = 120, message = "邮箱过长")
        String email,

        @NotBlank(message = "角色不能为空")
        String roleCode,

        @NotBlank(message = "所属网络不能为空")
        String zoneCode,

        Boolean enabled) {
}