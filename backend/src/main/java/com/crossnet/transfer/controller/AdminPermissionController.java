package com.crossnet.transfer.controller;

import com.crossnet.transfer.common.ApiResponse;
import com.crossnet.transfer.dto.PermissionDto;
import com.crossnet.transfer.service.RoleService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/admin/permissions")
@PreAuthorize("hasAuthority('admin:access')")
public class AdminPermissionController {

    private final RoleService roleService;

    public AdminPermissionController(RoleService roleService) {
        this.roleService = roleService;
    }

    @GetMapping
    public ApiResponse<List<PermissionDto>> list() {
        return ApiResponse.ok(roleService.permissions());
    }
}