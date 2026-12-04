package com.crossnet.transfer.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record UpdateMailTemplateRequest(
        @NotBlank(message = "邮件主题不能为空")
        @Size(max = 300, message = "邮件主题过长")
        String subject,

        @NotBlank(message = "邮件内容不能为空")
        @Size(max = 4000, message = "邮件内容过长")
        String content,

        Boolean enabled) {
}