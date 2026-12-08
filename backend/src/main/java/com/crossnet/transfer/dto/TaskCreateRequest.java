package com.crossnet.transfer.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record TaskCreateRequest(
        @NotBlank(message = "传输标题不能为空")
        @Size(max = 120, message = "标题过长")
        String title,

        @NotNull(message = "请选择接收人")
        Long receiverId,

        @Size(max = 500, message = "备注过长")
        String remark,

        @NotBlank(message = "文件名不能为空")
        @Size(max = 255, message = "文件名过长")
        String fileName,

        @Positive(message = "文件大小必须大于 0")
        long fileSize,

        @NotBlank(message = "文件校验值不能为空")
        @Pattern(regexp = "^[a-fA-F0-9]{64}$", message = "SHA-256 格式不正确")
        String fileSha256,

        Integer chunkSize,

        @jakarta.validation.constraints.Min(value = 0, message = "有效期不能为负数")
        @jakarta.validation.constraints.Max(value = 3650, message = "有效期不能超过 3650 天")
        Integer expireDays,

        @jakarta.validation.constraints.Min(value = 0, message = "下载次数不能为负数")
        @jakarta.validation.constraints.Max(value = 999999, message = "下载次数过大")
        Integer maxDownloads,

        @Size(max = 50, message = "审批流编码过长")
        String flowCode,

        @Size(max = 50, message = "源区域编码过长")
        String srcZoneCode,

        @Size(max = 50, message = "目标区域编码过长")
        String dstZoneCode,

        @Size(max = 50, message = "密级编码过长")
        String securityLevelCode) {
}