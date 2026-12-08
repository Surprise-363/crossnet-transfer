package com.crossnet.transfer.dto;

/**
 * 批次级操作权限（由子任务聚合与当前用户身份派生），前端不得自行推断。
 */
public record BatchPermissionsDto(
        boolean canUpload,
        boolean canSubmit,
        boolean canCancel,
        boolean canApprove,
        boolean canReceive,
        boolean canDownload) {
}