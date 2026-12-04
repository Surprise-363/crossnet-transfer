package com.crossnet.transfer.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record FlowNodeRequest(
        @Positive(message = "节点序号必须大于 0")
        @NotNull(message = "节点序号不能为空")
        Integer nodeOrder,

        @NotBlank(message = "节点名称不能为空")
        @Size(max = 100, message = "节点名称过长")
        String name,

        @NotBlank(message = "审批人类型不能为空")
        String approverType,

        @NotBlank(message = "审批人不能为空")
        @Size(max = 100, message = "审批人取值过长")
        String approverValue,

        String signType) {
}