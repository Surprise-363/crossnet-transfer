package com.crossnet.transfer.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record UpdateZoneRequest(
        @NotBlank(message = "区域名称不能为空")
        @Size(max = 50, message = "区域名称过长")
        String name,

        @Size(max = 200, message = "描述过长")
        String description,

        Boolean enabled,

        @Size(max = 2000, message = "IP 段过长")
        String ipRanges,

        @Size(max = 2000, message = "排除 IP 段过长")
        String excludeRanges) {
}