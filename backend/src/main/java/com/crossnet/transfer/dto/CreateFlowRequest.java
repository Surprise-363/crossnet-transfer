package com.crossnet.transfer.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

public record CreateFlowRequest(
        @NotBlank(message = "流程编码不能为空")
        @Size(max = 50, message = "流程编码过长")
        @Pattern(regexp = "^[A-Za-z0-9_-]+$", message = "流程编码仅允许字母、数字、下划线和连字符")
        String code,

        @NotBlank(message = "流程名称不能为空")
        @Size(max = 100, message = "流程名称过长")
        String name,

        @Size(max = 500, message = "描述过长")
        String description,

        @NotEmpty(message = "至少需要一个审批节点")
        @Valid
        List<FlowNodeRequest> nodes) {
}