package com.crossnet.transfer.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

public record UpdateJobRequest(
        Boolean enabled,

        @NotNull(message = "执行间隔不能为空")
        @Min(value = 1000, message = "执行间隔不能小于 1000 毫秒")
        Long intervalMs) {
}