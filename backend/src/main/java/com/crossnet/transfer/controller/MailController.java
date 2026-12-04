package com.crossnet.transfer.controller;

import com.crossnet.transfer.common.ApiResponse;
import com.crossnet.transfer.common.PageResult;
import com.crossnet.transfer.dto.MailRecordDto;
import com.crossnet.transfer.dto.MailTemplateDto;
import com.crossnet.transfer.dto.UpdateMailTemplateRequest;
import com.crossnet.transfer.service.MailService;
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
@RequestMapping("/api/mail")
@PreAuthorize("hasAuthority('admin:access')")
public class MailController {

    private final MailService mailService;

    public MailController(MailService mailService) {
        this.mailService = mailService;
    }

    @GetMapping("/templates")
    public ApiResponse<List<MailTemplateDto>> templates() {
        return ApiResponse.ok(mailService.templates());
    }

    @PutMapping("/templates/{id}")
    public ApiResponse<MailTemplateDto> updateTemplate(@PathVariable Long id,
                                                       @Valid @RequestBody UpdateMailTemplateRequest request) {
        return ApiResponse.ok(mailService.updateTemplate(id, request));
    }

    @GetMapping("/records")
    public ApiResponse<PageResult<MailRecordDto>> records(
            @RequestParam(defaultValue = "") String status,
            @RequestParam(defaultValue = "") String keyword,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(mailService.records(status, keyword, page, size));
    }

    @PostMapping("/records/{id}/retry")
    public ApiResponse<MailRecordDto> retry(@PathVariable Long id) {
        return ApiResponse.ok(mailService.retry(id));
    }
}