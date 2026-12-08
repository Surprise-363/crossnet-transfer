package com.crossnet.transfer.controller;

import com.crossnet.transfer.common.ApiResponse;
import com.crossnet.transfer.common.PageResult;
import com.crossnet.transfer.dto.ApprovalCountsDto;
import com.crossnet.transfer.dto.ApprovalDelegateRequest;
import com.crossnet.transfer.dto.ApprovalRequest;
import com.crossnet.transfer.dto.DownloadFileDto;
import com.crossnet.transfer.dto.DownloadStartResponse;
import com.crossnet.transfer.dto.StatsDto;
import com.crossnet.transfer.dto.TaskCreateRequest;
import com.crossnet.transfer.dto.TaskDetailDto;
import com.crossnet.transfer.dto.TaskDto;
import com.crossnet.transfer.service.TaskService;
import jakarta.validation.Valid;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRange;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.BufferedInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

@RestController
@RequestMapping("/api/tasks")
public class TaskController {

    private final TaskService taskService;

    public TaskController(TaskService taskService) {
        this.taskService = taskService;
    }

    @PostMapping
    public ApiResponse<TaskDto> create(@Valid @RequestBody TaskCreateRequest request) {
        return ApiResponse.ok(taskService.create(request));
    }

    @GetMapping
    public ApiResponse<PageResult<TaskDto>> list(
            @RequestParam(defaultValue = "mine") String scope,
            @RequestParam(defaultValue = "") String keyword,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return ApiResponse.ok(taskService.list(scope, keyword, page, size));
    }

    @GetMapping("/stats")
    public ApiResponse<StatsDto> stats() {
        return ApiResponse.ok(taskService.stats());
    }

    @GetMapping("/approval-counts")
    public ApiResponse<ApprovalCountsDto> approvalCounts() {
        return ApiResponse.ok(taskService.approvalCounts());
    }

    @PostMapping("/{id}/delegate-approval")
    public ApiResponse<TaskDto> delegateApproval(@PathVariable Long id,
                                                 @Valid @RequestBody ApprovalDelegateRequest request) {
        return ApiResponse.ok(taskService.delegateApproval(id, request.approverId(), request.comment()));
    }

    @GetMapping("/{id}")
    public ApiResponse<TaskDetailDto> detail(@PathVariable Long id) {
        return ApiResponse.ok(taskService.detail(id));
    }

    @PostMapping("/{id}/submit")
    public ApiResponse<TaskDto> submit(@PathVariable Long id) {
        return ApiResponse.ok(taskService.submit(id));
    }

    @PostMapping("/{id}/cancel")
    public ApiResponse<TaskDto> cancel(@PathVariable Long id) {
        return ApiResponse.ok(taskService.cancel(id));
    }

    @PostMapping("/{id}/approve")
    public ApiResponse<TaskDto> approve(@PathVariable Long id,
                                        @RequestBody(required = false) ApprovalRequest request) {
        return ApiResponse.ok(taskService.approve(id, request == null ? null : request.comment()));
    }

    @PostMapping("/{id}/reject")
    public ApiResponse<TaskDto> reject(@PathVariable Long id,
                                       @RequestBody(required = false) ApprovalRequest request) {
        return ApiResponse.ok(taskService.reject(id, request == null ? null : request.comment()));
    }

    @PostMapping("/{id}/receive")
    public ApiResponse<TaskDto> receive(@PathVariable Long id) {
        return ApiResponse.ok(taskService.receive(id));
    }

    @GetMapping("/{id}/download")
    public ResponseEntity<Resource> download(@PathVariable Long id) {
        DownloadFileDto file = taskService.prepareDownload(id);
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(file.fileName(), StandardCharsets.UTF_8)
                .build();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .contentLength(file.size())
                .body(new FileSystemResource(file.path()));
    }

    /**
     * 断点续传下载起始：校验通过后计数 +1，返回 10 分钟有效的下载令牌与文件元数据。
     */
    @PostMapping("/{id}/download/start")
    public ApiResponse<DownloadStartResponse> downloadStart(@PathVariable Long id) {
        return ApiResponse.ok(taskService.startDownload(id));
    }

    /**
     * 令牌下载内容：支持单段 HTTP Range（206），无 Range 返回 200 整文件；不重复计数。
     */
    @GetMapping("/{id}/download/content")
    public ResponseEntity<StreamingResponseBody> downloadContent(
            @PathVariable Long id,
            @RequestParam("token") String token,
            @RequestHeader(value = HttpHeaders.RANGE, required = false) String rangeHeader) {
        DownloadFileDto file = taskService.authorizeDownloadContent(id, token);
        long total = file.size();
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(file.fileName(), StandardCharsets.UTF_8)
                .build();

        long start = 0;
        long length = total;
        HttpStatus status = HttpStatus.OK;
        if (rangeHeader != null && !rangeHeader.isBlank()) {
            List<HttpRange> ranges;
            try {
                ranges = HttpRange.parseRanges(rangeHeader);
            } catch (IllegalArgumentException ex) {
                return ResponseEntity.status(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE)
                        .header(HttpHeaders.CONTENT_RANGE, "bytes */" + total)
                        .build();
            }
            if (ranges.size() != 1) {
                return ResponseEntity.status(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE)
                        .header(HttpHeaders.CONTENT_RANGE, "bytes */" + total)
                        .build();
            }
            HttpRange range = ranges.get(0);
            start = range.getRangeStart(total);
            long end = range.getRangeEnd(total);
            if (start > end || start >= total) {
                return ResponseEntity.status(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE)
                        .header(HttpHeaders.CONTENT_RANGE, "bytes */" + total)
                        .build();
            }
            length = end - start + 1;
            status = HttpStatus.PARTIAL_CONTENT;
        }

        final long offset = start;
        final long bytes = length;
        StreamingResponseBody body = outputStream -> {
            try (InputStream in = new BufferedInputStream(Files.newInputStream(file.path()))) {
                in.skipNBytes(offset);
                byte[] buffer = new byte[64 * 1024];
                long remaining = bytes;
                while (remaining > 0) {
                    int read = in.read(buffer, 0, (int) Math.min(buffer.length, remaining));
                    if (read < 0) {
                        break;
                    }
                    outputStream.write(buffer, 0, read);
                    remaining -= read;
                }
                outputStream.flush();
            }
        };
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(status)
                .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .contentLength(bytes);
        if (status == HttpStatus.PARTIAL_CONTENT) {
            builder.header(HttpHeaders.CONTENT_RANGE, "bytes " + offset + "-" + (offset + bytes - 1) + "/" + total);
        }
        return builder.body(body);
    }
}