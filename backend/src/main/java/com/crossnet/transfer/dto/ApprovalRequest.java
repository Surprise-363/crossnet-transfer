package com.crossnet.transfer.dto;

import jakarta.validation.constraints.Size;

public record ApprovalRequest(
        @Size(max = 500, message = "审批意见过长")
        String comment) {
}