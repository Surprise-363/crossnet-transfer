package com.crossnet.transfer.dto;

import com.crossnet.transfer.entity.MailRecord;

import java.time.Instant;

public record MailRecordDto(
        Long id,
        String templateCode,
        Long taskId,
        String recipients,
        String subject,
        String body,
        String status,
        String error,
        Instant createdAt,
        int retryCount) {

    public static MailRecordDto from(MailRecord record) {
        return new MailRecordDto(record.getId(), record.getTemplateCode(), record.getTaskId(),
                record.getRecipients(), record.getSubject(), record.getBody(), record.getStatus(),
                record.getError(), record.getCreatedAt(), record.getRetryCount());
    }
}