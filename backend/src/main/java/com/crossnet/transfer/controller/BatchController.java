package com.crossnet.transfer.controller;

import com.crossnet.transfer.common.ApiResponse;
import com.crossnet.transfer.common.PageResult;
import com.crossnet.transfer.dto.ApprovalRequest;
import com.crossnet.transfer.dto.BatchCreateRequest;
import com.crossnet.transfer.dto.BatchDto;
import com.crossnet.transfer.service.BatchService;
import jakarta.validation.Valid;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 批量传输：父任务 + 子任务的创建、列表、提交流转与 ZIP 打包下载。
 * 批量审批/接收按子任务逐个推进现有状态机（多级流程每次一个节点）。
 */
@RestController
@RequestMapping("/api/batches")
public class BatchController {

    private final BatchService batchService;

    public BatchController(BatchService batchService) {
        this.batchService = batchService;
    }

    @PostMapping
    public ApiResponse<BatchDto> create(@Valid @RequestBody BatchCreateRequest request) {
        return ApiResponse.ok(batchService.create(request));
    }

    @GetMapping
    public ApiResponse<PageResult<BatchDto>> list(
            @RequestParam(defaultValue = "mine") String scope,
            @RequestParam(defaultValue = "") String keyword,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return ApiResponse.ok(batchService.list(scope, keyword, page, size));
    }

    @GetMapping("/{id}")
    public ApiResponse<BatchDto> detail(@PathVariable Long id) {
        return ApiResponse.ok(batchService.detail(id));
    }

    @PostMapping("/{id}/submit")
    public ApiResponse<BatchDto> submit(@PathVariable Long id) {
        return ApiResponse.ok(batchService.submit(id));
    }

    @PostMapping("/{id}/cancel")
    public ApiResponse<BatchDto> cancel(@PathVariable Long id) {
        return ApiResponse.ok(batchService.cancel(id));
    }

    @PostMapping("/{id}/approve")
    public ApiResponse<BatchDto> approve(@PathVariable Long id,
                                         @RequestBody(required = false) ApprovalRequest request) {
        return ApiResponse.ok(batchService.approve(id, request == null ? null : request.comment()));
    }

    @PostMapping("/{id}/receive")
    public ApiResponse<BatchDto> receive(@PathVariable Long id) {
        return ApiResponse.ok(batchService.receive(id));
    }

    /**
     * ZIP 流式打包下载：文件名去重且保留中文；逐子任务校验并计数；不支持 Range/续传。
     */
    @GetMapping("/{id}/download")
    public ResponseEntity<StreamingResponseBody> download(@PathVariable Long id) {
        BatchService.BatchZipPlan plan = batchService.prepareZip(id);
        StreamingResponseBody body = outputStream -> {
            try (ZipOutputStream zip = new ZipOutputStream(outputStream, StandardCharsets.UTF_8)) {
                for (BatchService.ZipEntrySource entry : plan.entries()) {
                    zip.putNextEntry(new ZipEntry(entry.entryName()));
                    Files.copy(entry.path(), zip);
                    zip.closeEntry();
                }
                zip.finish();
                outputStream.flush();
            }
        };
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(plan.zipFileName(), StandardCharsets.UTF_8)
                .build();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .header(HttpHeaders.ACCEPT_RANGES, "none")
                .contentType(MediaType.parseMediaType("application/zip"))
                .body(body);
    }
}