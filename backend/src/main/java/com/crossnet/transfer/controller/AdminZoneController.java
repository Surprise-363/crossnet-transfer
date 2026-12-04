package com.crossnet.transfer.controller;

import com.crossnet.transfer.common.ApiResponse;
import com.crossnet.transfer.dto.CreateZoneRequest;
import com.crossnet.transfer.dto.UpdateZoneRequest;
import com.crossnet.transfer.dto.ZoneDto;
import com.crossnet.transfer.service.ZoneService;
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
@RequestMapping("/api/admin/zones")
@PreAuthorize("hasAuthority('admin:access')")
public class AdminZoneController {

    private final ZoneService zoneService;

    public AdminZoneController(ZoneService zoneService) {
        this.zoneService = zoneService;
    }

    @GetMapping
    public ApiResponse<List<ZoneDto>> list() {
        return ApiResponse.ok(zoneService.list());
    }

    @PostMapping
    public ApiResponse<ZoneDto> create(@Valid @RequestBody CreateZoneRequest request) {
        return ApiResponse.ok(zoneService.create(request));
    }

    @PutMapping("/{id}")
    public ApiResponse<ZoneDto> update(@PathVariable Long id,
                                       @Valid @RequestBody UpdateZoneRequest request) {
        return ApiResponse.ok(zoneService.update(id, request));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable Long id) {
        zoneService.delete(id);
        return ApiResponse.ok();
    }
}