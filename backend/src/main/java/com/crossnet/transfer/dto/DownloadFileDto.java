package com.crossnet.transfer.dto;

import java.nio.file.Path;

/**
 * 下载源描述：size 为明文大小；加密任务提供文件 IV 与包裹后的 DEK，供控制器/打包器打开解密流。
 * 密钥字段仅服务端内部使用，不得出现在任务 DTO 或日志中。
 */
public record DownloadFileDto(
        Path path,
        String fileName,
        long size,
        boolean encrypted,
        String encryptionIv,
        String wrappedKey) {
}