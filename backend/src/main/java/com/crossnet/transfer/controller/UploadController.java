package com.crossnet.transfer.controller;

import com.crossnet.transfer.common.ApiResponse;
import com.crossnet.transfer.dto.ChunkUploadResponse;
import com.crossnet.transfer.dto.CompleteUploadResponse;
import com.crossnet.transfer.dto.UploadInitResponse;
import com.crossnet.transfer.dto.UploadStatusResponse;
import com.crossnet.transfer.service.UploadService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/tasks/{id}/upload")
public class UploadController {

    private final UploadService uploadService;

    public UploadController(UploadService uploadService) {
        this.uploadService = uploadService;
    }

    @PostMapping("/init")
    public ApiResponse<UploadInitResponse> init(@PathVariable Long id) {
        return ApiResponse.ok(uploadService.init(id));
    }

    @GetMapping("/status")
    public ApiResponse<UploadStatusResponse> status(@PathVariable Long id) {
        return ApiResponse.ok(uploadService.status(id));
    }

    @PostMapping("/chunks/{index}")
    public ApiResponse<ChunkUploadResponse> uploadChunk(@PathVariable Long id,
                                                        @PathVariable int index,
                                                        @RequestParam("file") MultipartFile file,
                                                        @RequestParam(value = "sha256", required = false) String sha256) {
        return ApiResponse.ok(uploadService.uploadChunk(id, index, file, sha256));
    }

    @PostMapping("/complete")
    public ApiResponse<CompleteUploadResponse> complete(@PathVariable Long id) {
        return ApiResponse.ok(uploadService.complete(id));
    }
}