package com.crossnet.transfer.controller;

import com.crossnet.transfer.common.ApiResponse;
import com.crossnet.transfer.dto.ConfigItemDto;
import com.crossnet.transfer.dto.UpdateConfigRequest;
import com.crossnet.transfer.service.ConfigService;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/admin/config")
public class AdminConfigController {

    private final ConfigService configService;

    public AdminConfigController(ConfigService configService) {
        this.configService = configService;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('admin:access')")
    public ApiResponse<List<ConfigItemDto>> catalog() {
        return ApiResponse.ok(configService.catalog());
    }

    @PutMapping
    @PreAuthorize("hasAuthority('admin:access')")
    public ApiResponse<ConfigItemDto> update(@Valid @RequestBody UpdateConfigRequest request) {
        return ApiResponse.ok(configService.set(request.key(), request.value()));
    }
}