package com.crossnet.transfer.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateDlpRuleRequest(
        @NotBlank(message = "规则名不能为空")
        @Size(max = 120, message = "规则名不能超过 120 个字符")
        String name,
        @NotBlank(message = "正则表达式不能为空")
        @Size(max = 500, message = "正则表达式不能超过 500 个字符")
        String pattern,
        String severity,
        String action,
        Boolean enabled,
        @Size(max = 500, message = "说明不能超过 500 个字符")
        String description) {
}