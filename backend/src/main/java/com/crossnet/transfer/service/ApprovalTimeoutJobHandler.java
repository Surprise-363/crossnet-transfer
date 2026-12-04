package com.crossnet.transfer.service;

import org.springframework.stereotype.Component;

/**
 * 审批超时扫描任务。改由调度器驱动（ApprovalTimeoutService.scanOverdue 已移除 @Scheduled）。
 */
@Component
public class ApprovalTimeoutJobHandler implements JobHandler {

    public static final String CODE = "approval-timeout";

    private final ApprovalTimeoutService approvalTimeoutService;

    public ApprovalTimeoutJobHandler(ApprovalTimeoutService approvalTimeoutService) {
        this.approvalTimeoutService = approvalTimeoutService;
    }

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public void run() {
        approvalTimeoutService.scanOverdue();
    }
}