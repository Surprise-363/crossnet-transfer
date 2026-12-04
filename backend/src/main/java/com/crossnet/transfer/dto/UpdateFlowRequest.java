package com.crossnet.transfer.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

public record UpdateFlowRequest(
        @NotBlank(message = "流程名称不能为空")
        @Size(max = 100, message = "流程名称过长")
        String name,

        @Size(max = 500, message = "描述过长")
        String description,

        Boolean enabled,

        @Valid
        List<FlowNodeRequest> nodes) {
}