package com.crossnet.transfer.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record UpdateConfigRequest(
        @NotBlank(message = "配置项不能为空")
        @Size(max = 100, message = "配置项过长")
        String key,

        @Size(max = 2000, message = "配置值过长")
        String value) {
}