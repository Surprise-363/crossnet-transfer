package com.crossnet.transfer.service;

import com.crossnet.transfer.common.ApiException;
import com.crossnet.transfer.entity.TransferTask;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DownloadPolicyTest {

    private final DownloadPolicy policy = new DownloadPolicy();

    private TransferTask task() {
        TransferTask task = new TransferTask();
        task.setExpireAt(Instant.now().plus(1, ChronoUnit.DAYS));
        task.setMaxDownloads(2);
        task.setDownloadCount(0);
        return task;
    }

    @Test
    void downloadableWithinWindowAndQuota() {
        TransferTask task = task();
        assertTrue(policy.isDownloadable(task, Instant.now()));
        policy.assertDownloadable(task, Instant.now());
    }

    @Test
    void expiredTaskIsRejected() {
        TransferTask task = task();
        task.setExpireAt(Instant.now().minus(1, ChronoUnit.HOURS));
        assertTrue(policy.isExpired(task, Instant.now()));
        assertFalse(policy.isDownloadable(task, Instant.now()));
        ApiException error = assertThrows(ApiException.class, () -> policy.assertDownloadable(task, Instant.now()));
        assertTrue(error.getMessage().contains("有效期"));
    }

    @Test
    void exhaustedQuotaIsRejected() {
        TransferTask task = task();
        task.setDownloadCount(2);
        assertTrue(policy.isExhausted(task));
        assertFalse(policy.isDownloadable(task, Instant.now()));
        ApiException error = assertThrows(ApiException.class, () -> policy.assertDownloadable(task, Instant.now()));
        assertTrue(error.getMessage().contains("次数"));
    }

    @Test
    void unlimitedQuotaNeverExhausts() {
        TransferTask task = task();
        task.setMaxDownloads(0);
        task.setDownloadCount(999);
        assertFalse(policy.isExhausted(task));
        assertTrue(policy.isDownloadable(task, Instant.now()));
    }
}