package com.crossnet.transfer.dto;

import com.crossnet.transfer.entity.FlowNode;

public record FlowNodeDto(
        Long id,
        int nodeOrder,
        String name,
        String approverType,
        String approverValue,
        String signType) {

    public static FlowNodeDto from(FlowNode node) {
        return new FlowNodeDto(node.getId(), node.getNodeOrder(), node.getName(),
                node.getApproverType(), node.getApproverValue(), node.getSignType());
    }
}