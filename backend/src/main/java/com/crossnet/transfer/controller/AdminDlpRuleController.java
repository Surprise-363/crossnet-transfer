package com.crossnet.transfer.controller;

import com.crossnet.transfer.common.ApiResponse;
import com.crossnet.transfer.dto.CreateDlpRuleRequest;
import com.crossnet.transfer.dto.DlpRuleDto;
import com.crossnet.transfer.dto.DlpTestRequest;
import com.crossnet.transfer.dto.DlpTestResultDto;
import com.crossnet.transfer.dto.UpdateDlpRuleRequest;
import com.crossnet.transfer.service.DlpRuleService;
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
 * 管理端 DLP 规则库：规则 CRUD 与正则在线测试。
 * 变更即时生效；测试接口只返回是否匹配与次数，不返回匹配原文。
 */
@RestController
@RequestMapping("/api/admin/dlp-rules")
@PreAuthorize("hasAuthority('admin:access')")
public class AdminDlpRuleController {

    private final DlpRuleService dlpRuleService;

    public AdminDlpRuleController(DlpRuleService dlpRuleService) {
        this.dlpRuleService = dlpRuleService;
    }

    @GetMapping
    public ApiResponse<List<DlpRuleDto>> list() {
        return ApiResponse.ok(dlpRuleService.list());
    }

    @PostMapping
    public ApiResponse<DlpRuleDto> create(@Valid @RequestBody CreateDlpRuleRequest request) {
        return ApiResponse.ok(dlpRuleService.create(request));
    }

    @PutMapping("/{id}")
    public ApiResponse<DlpRuleDto> update(@PathVariable Long id,
                                          @Valid @RequestBody UpdateDlpRuleRequest request) {
        return ApiResponse.ok(dlpRuleService.update(id, request));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable Long id) {
        dlpRuleService.delete(id);
        return ApiResponse.ok();
    }

    @PostMapping("/test")
    public ApiResponse<DlpTestResultDto> test(@Valid @RequestBody DlpTestRequest request) {
        return ApiResponse.ok(dlpRuleService.test(request.pattern(), request.sample()));
    }
}