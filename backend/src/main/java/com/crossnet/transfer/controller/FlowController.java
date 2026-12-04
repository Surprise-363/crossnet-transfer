package com.crossnet.transfer.controller;

import com.crossnet.transfer.common.ApiResponse;
import com.crossnet.transfer.dto.FlowOptionDto;
import com.crossnet.transfer.service.FlowService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 已登录用户可读取启用的审批流，用于创建任务时选择。 */
@RestController
@RequestMapping("/api/flows")
public class FlowController {

    private final FlowService flowService;

    public FlowController(FlowService flowService) {
        this.flowService = flowService;
    }

    @GetMapping
    public ApiResponse<List<FlowOptionDto>> list() {
        return ApiResponse.ok(flowService.listEnabled());
    }
}