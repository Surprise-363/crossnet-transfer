package com.crossnet.transfer.service;

import org.springframework.stereotype.Component;

/**
 * 留存到期清理任务：删除过期已摆渡/已接收任务的接收区文件并标记 purgedAt。
 */
@Component
public class RetentionCleanupJobHandler implements JobHandler {

    public static final String CODE = "retention-cleanup";

    private final RetentionCleanupService retentionCleanupService;

    public RetentionCleanupJobHandler(RetentionCleanupService retentionCleanupService) {
        this.retentionCleanupService = retentionCleanupService;
    }

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public void run() {
        retentionCleanupService.purgeDue();
    }
}