package com.crossnet.transfer.dto;

/**
 * 断点续传下载起始响应：短时令牌 + 文件元数据，供 Range 分段下载与完成后 SHA-256 比对。
 */
public record DownloadStartResponse(
        String downloadToken,
        String fileName,
        long fileSize,
        String fileSha256) {
}