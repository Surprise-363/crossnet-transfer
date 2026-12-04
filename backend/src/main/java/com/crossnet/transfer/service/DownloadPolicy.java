package com.crossnet.transfer.service;

import com.crossnet.transfer.common.ApiException;
import com.crossnet.transfer.entity.TransferTask;
import org.springframework.stereotype.Component;

import java.time.Instant;

@Component
public class DownloadPolicy {

    public boolean isExpired(TransferTask task, Instant now) {
        return task.getExpireAt() != null && task.getExpireAt().isBefore(now);
    }

    public boolean isExhausted(TransferTask task) {
        return task.getMaxDownloads() > 0 && task.getDownloadCount() >= task.getMaxDownloads();
    }

    public boolean isDownloadable(TransferTask task, Instant now) {
        return !isExpired(task, now) && !isExhausted(task);
    }

    public void assertDownloadable(TransferTask task, Instant now) {
        if (isExpired(task, now)) {
            throw ApiException.forbidden("文件已过有效期，无法下载");
        }
        if (isExhausted(task)) {
            throw ApiException.forbidden("下载次数已达上限，无法下载");
        }
    }
}