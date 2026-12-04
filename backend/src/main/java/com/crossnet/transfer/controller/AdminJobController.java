package com.crossnet.transfer.controller;

import com.crossnet.transfer.common.ApiResponse;
import com.crossnet.transfer.common.PageResult;
import com.crossnet.transfer.dto.SysJobDto;
import com.crossnet.transfer.dto.SysJobLogDto;
import com.crossnet.transfer.dto.UpdateJobRequest;
import com.crossnet.transfer.service.JobService;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/admin/jobs")
@PreAuthorize("hasAuthority('admin:access')")
public class AdminJobController {

    private final JobService jobService;

    public AdminJobController(JobService jobService) {
        this.jobService = jobService;
    }

    @GetMapping
    public ApiResponse<List<SysJobDto>> list() {
        return ApiResponse.ok(jobService.list());
    }

    @PutMapping("/{id}")
    public ApiResponse<SysJobDto> update(@PathVariable Long id,
                                         @Valid @RequestBody UpdateJobRequest request) {
        return ApiResponse.ok(jobService.update(id, request));
    }

    @PostMapping("/{id}/run")
    public ApiResponse<SysJobLogDto> run(@PathVariable Long id) {
        return ApiResponse.ok(jobService.runNow(id));
    }

    @GetMapping("/{code}/logs")
    public ApiResponse<PageResult<SysJobLogDto>> logs(@PathVariable String code,
                                                      @RequestParam(defaultValue = "1") int page,
                                                      @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(jobService.logs(code, page, size));
    }
}