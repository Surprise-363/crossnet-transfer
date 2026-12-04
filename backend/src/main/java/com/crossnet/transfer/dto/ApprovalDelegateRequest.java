package com.crossnet.transfer.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record ApprovalDelegateRequest(
        @NotNull(message = "请选择转审对象") Long approverId,
        @Size(max = 500, message = "转审说明过长") String comment) {
}