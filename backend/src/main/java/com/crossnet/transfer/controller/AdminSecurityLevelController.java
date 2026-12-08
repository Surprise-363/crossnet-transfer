package com.crossnet.transfer.controller;

import com.crossnet.transfer.common.ApiResponse;
import com.crossnet.transfer.dto.CreateSecurityLevelRequest;
import com.crossnet.transfer.dto.SecurityLevelDto;
import com.crossnet.transfer.dto.UpdateSecurityLevelRequest;
import com.crossnet.transfer.service.SecurityLevelService;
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

/**
 * 管理端密级配置：内置密级与被任务引用的密级不可删除。
 */
@RestController
@RequestMapping("/api/admin/security-levels")
@PreAuthorize("hasAuthority('admin:access')")
public class AdminSecurityLevelController {

    private final SecurityLevelService securityLevelService;

    public AdminSecurityLevelController(SecurityLevelService securityLevelService) {
        this.securityLevelService = securityLevelService;
    }

    @GetMapping
    public ApiResponse<List<SecurityLevelDto>> list() {
        return ApiResponse.ok(securityLevelService.list());
    }

    @PostMapping
    public ApiResponse<SecurityLevelDto> create(@Valid @RequestBody CreateSecurityLevelRequest request) {
        return ApiResponse.ok(securityLevelService.create(request));
    }

    @PutMapping("/{id}")
    public ApiResponse<SecurityLevelDto> update(@PathVariable Long id,
                                                @Valid @RequestBody UpdateSecurityLevelRequest request) {
        return ApiResponse.ok(securityLevelService.update(id, request));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable Long id) {
        securityLevelService.delete(id);
        return ApiResponse.ok();
    }
}