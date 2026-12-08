package com.crossnet.transfer.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 批量传输创建请求：一个批次 + 1..50 个文件，每个文件生成一个子 TransferTask。
 */
public record BatchCreateRequest(
        @NotBlank(message = "批量标题不能为空")
        @Size(max = 120, message = "标题过长")
        String title,

        @NotNull(message = "请选择接收人")
        Long receiverId,

        @Size(max = 500, message = "备注过长")
        String remark,

        @Size(max = 50, message = "源区域编码过长")
        String srcZoneCode,

        @Size(max = 50, message = "目标区域编码过长")
        String dstZoneCode,

        @jakarta.validation.constraints.Min(value = 0, message = "有效期不能为负数")
        @jakarta.validation.constraints.Max(value = 3650, message = "有效期不能超过 3650 天")
        Integer expireDays,

        @jakarta.validation.constraints.Min(value = 0, message = "下载次数不能为负数")
        @jakarta.validation.constraints.Max(value = 999999, message = "下载次数过大")
        Integer maxDownloads,

        @Size(max = 50, message = "密级编码过长")
        String securityLevelCode,

        @NotEmpty(message = "请至少选择一个文件")
        @Size(max = 50, message = "单批次最多 50 个文件")
        List<@Valid BatchFileRequest> files) {

    public record BatchFileRequest(
            @NotBlank(message = "文件名不能为空")
            @Size(max = 255, message = "文件名过长")
            String fileName,

            @Positive(message = "文件大小必须大于 0")
            long fileSize,

            @NotBlank(message = "文件校验值不能为空")
            @Pattern(regexp = "^[a-fA-F0-9]{64}$", message = "SHA-256 格式不正确")
            String fileSha256,

            @Min(value = 1, message = "分片大小不合法")
            @Max(value = 64 * 1024 * 1024, message = "分片大小不合法")
            Integer chunkSize) {
    }
}