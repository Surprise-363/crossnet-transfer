package com.crossnet.transfer.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CreateSecurityLevelRequest(
        @NotBlank(message = "密级编码不能为空")
        @Size(max = 50, message = "密级编码过长")
        @Pattern(regexp = "^[A-Za-z0-9_-]+$", message = "密级编码仅允许字母、数字、下划线和中划线")
        String code,

        @NotBlank(message = "密级名称不能为空")
        @Size(max = 50, message = "密级名称过长")
        String name,

        @Min(value = 0, message = "排序号不能为负数")
        @Max(value = 9999, message = "排序号过大")
        Integer sortOrder,

        @Size(max = 200, message = "说明过长")
        String description,

        @Min(value = 0, message = "留存天数不能为负数")
        @Max(value = 3650, message = "留存天数不能超过 3650 天")
        Integer retentionDays,

        Boolean secureDelete,

        @Size(max = 50, message = "审批流编码过长")
        String defaultFlowCode,

        Boolean enabled) {
}