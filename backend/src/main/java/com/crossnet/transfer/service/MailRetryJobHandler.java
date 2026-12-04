package com.crossnet.transfer.service;

import org.springframework.stereotype.Component;

/**
 * 邮件失败自动重发任务。
 */
@Component
public class MailRetryJobHandler implements JobHandler {

    public static final String CODE = "mail-retry";

    private final MailRetryService mailRetryService;

    public MailRetryJobHandler(MailRetryService mailRetryService) {
        this.mailRetryService = mailRetryService;
    }

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public void run() {
        mailRetryService.retryDue();
    }
}