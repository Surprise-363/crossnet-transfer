package com.crossnet.transfer.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record UpdateUserRequest(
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

        Boolean enabled,

        @Size(min = 6, max = 64, message = "密码长度需为 6-64 位")
        String password) {
}