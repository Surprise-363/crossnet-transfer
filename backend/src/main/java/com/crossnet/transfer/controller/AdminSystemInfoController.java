package com.crossnet.transfer.controller;

import com.crossnet.transfer.common.ApiResponse;
import com.crossnet.transfer.dto.SystemInfoDto;
import com.crossnet.transfer.service.SystemInfoService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/system-info")
public class AdminSystemInfoController {

    private final SystemInfoService systemInfoService;

    public AdminSystemInfoController(SystemInfoService systemInfoService) {
        this.systemInfoService = systemInfoService;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('admin:access')")
    public ApiResponse<SystemInfoDto> systemInfo() {
        return ApiResponse.ok(systemInfoService.collect());
    }
}