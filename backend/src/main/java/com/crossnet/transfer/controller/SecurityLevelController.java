package com.crossnet.transfer.controller;

import com.crossnet.transfer.common.ApiResponse;
import com.crossnet.transfer.dto.SecurityLevelOptionDto;
import com.crossnet.transfer.service.SecurityLevelService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 已登录用户可选密级（新建任务/批量时使用）。
 */
@RestController
@RequestMapping("/api/security-levels")
public class SecurityLevelController {

    private final SecurityLevelService securityLevelService;

    public SecurityLevelController(SecurityLevelService securityLevelService) {
        this.securityLevelService = securityLevelService;
    }

    @GetMapping
    public ApiResponse<List<SecurityLevelOptionDto>> list() {
        return ApiResponse.ok(securityLevelService.listEnabled());
    }
}