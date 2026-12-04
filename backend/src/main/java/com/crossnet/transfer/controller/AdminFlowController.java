package com.crossnet.transfer.controller;

import com.crossnet.transfer.common.ApiResponse;
import com.crossnet.transfer.dto.CreateFlowRequest;
import com.crossnet.transfer.dto.FlowDefinitionDto;
import com.crossnet.transfer.dto.UpdateFlowRequest;
import com.crossnet.transfer.service.FlowService;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/admin/flows")
@PreAuthorize("hasAuthority('admin:access')")
public class AdminFlowController {

    private final FlowService flowService;

    public AdminFlowController(FlowService flowService) {
        this.flowService = flowService;
    }

    @GetMapping
    public ApiResponse<List<FlowDefinitionDto>> list() {
        return ApiResponse.ok(flowService.list());
    }

    @PostMapping
    public ApiResponse<FlowDefinitionDto> create(@Valid @RequestBody CreateFlowRequest request) {
        return ApiResponse.ok(flowService.create(request));
    }

    @PutMapping("/{id}")
    public ApiResponse<FlowDefinitionDto> update(@PathVariable Long id,
                                                 @Valid @RequestBody UpdateFlowRequest request) {
        return ApiResponse.ok(flowService.update(id, request));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable Long id) {
        flowService.delete(id);
        return ApiResponse.ok();
    }
}