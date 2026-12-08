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
import com.crossnet.transfer.service.CryptoService;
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
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

@RestController
@RequestMapping("/api/tasks")
public class TaskController {

    private final TaskService taskService;
    private final CryptoService cryptoService;

    public TaskController(TaskService taskService, CryptoService cryptoService) {
        this.taskService = taskService;
        this.cryptoService = cryptoService;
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

    /**
     * 旧整文件下载入口（保持兼容）：明文任务仍返回文件资源；加密任务返回解密流，Content-Length 为明文大小。
     */
    @GetMapping("/{id}/download")
    public ResponseEntity<?> download(@PathVariable Long id, jakarta.servlet.http.HttpServletResponse response)
            throws IOException {
        DownloadFileDto file = taskService.prepareDownload(id);
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(file.fileName(), StandardCharsets.UTF_8)
                .build();
        if (!file.encrypted()) {
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                    .contentType(MediaType.APPLICATION_OCTET_STREAM)
                    .contentLength(file.size())
                    .body(new FileSystemResource(file.path()));
        }
        // 加密文件需解密为明文流：响应直接写出，Content-Length 为明文大小。
        response.setStatus(HttpStatus.OK.value());
        response.setContentType(MediaType.APPLICATION_OCTET_STREAM_VALUE);
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION, disposition.toString());
        response.setHeader(HttpHeaders.ACCEPT_RANGES, "bytes");
        response.setContentLengthLong(file.size());
        try (InputStream in = openContentStream(file, 0)) {
            in.transferTo(response.getOutputStream());
            response.getOutputStream().flush();
        }
        return null;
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
            try (InputStream in = openContentStream(file, offset)) {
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

    /**
     * 打开下载内容流：加密任务经 CryptoService 解密（从头解密并丢弃 skip 字节以支持 Range）；
     * 明文历史任务直接读文件后跳过 skip 字节。
     */
    private InputStream openContentStream(DownloadFileDto file, long skip) throws IOException {
        if (file.encrypted()) {
            return cryptoService.openDecryptedStream(file.path(), file.wrappedKey(), file.encryptionIv(), skip);
        }
        InputStream in = new BufferedInputStream(Files.newInputStream(file.path()));
        if (skip > 0) {
            in.skipNBytes(skip);
        }
        return in;
    }
}