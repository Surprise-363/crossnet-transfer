package com.crossnet.transfer.dto;

import com.crossnet.transfer.entity.FlowDefinition;

import java.util.List;

public record FlowDefinitionDto(
        Long id,
        String code,
        String name,
        String description,
        boolean enabled,
        boolean builtin,
        List<FlowNodeDto> nodes) {

    public static FlowDefinitionDto from(FlowDefinition definition) {
        return new FlowDefinitionDto(definition.getId(), definition.getCode(), definition.getName(),
                definition.getDescription(), definition.isEnabled(), definition.isBuiltin(),
                definition.getNodes().stream().map(FlowNodeDto::from).toList());
    }
}