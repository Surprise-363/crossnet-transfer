package com.crossnet.transfer.dto;

public record PermissionsDto(
        boolean canUpload,
        boolean canSubmit,
        boolean canCancel,
        boolean canApprove,
        boolean canReject,
        boolean canReceive,
        boolean canDownload) {
}