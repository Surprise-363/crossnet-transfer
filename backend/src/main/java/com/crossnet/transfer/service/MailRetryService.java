package com.crossnet.transfer.service;

import com.crossnet.transfer.entity.MailRecord;
import com.crossnet.transfer.repository.MailRecordRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

/**
 * 邮件失败自动重发：挑选 FAILED 且未达上限、nextRetryAt 到期的记录逐条重发。
 * 达到上限（app.notify.retry.max-attempts）的记录不再自动重试，保留 FAILED 供人工重发。
 */
@Service
public class MailRetryService {

    private static final Logger log = LoggerFactory.getLogger(MailRetryService.class);

    private final MailRecordRepository recordRepository;
    private final MailService mailService;
    private final ConfigService configService;

    public MailRetryService(MailRecordRepository recordRepository,
                            MailService mailService,
                            ConfigService configService) {
        this.recordRepository = recordRepository;
        this.mailService = mailService;
        this.configService = configService;
    }

    @Transactional
    public void retryDue() {
        int maxAttempts = configService.getInt(ConfigService.NOTIFY_RETRY_MAX_ATTEMPTS);
        if (maxAttempts <= 0) {
            return;
        }
        List<MailRecord> due = recordRepository.findRetryDue(maxAttempts, Instant.now());
        for (MailRecord record : due) {
            if (record.getRetryCount() >= maxAttempts) {
                continue;
            }
            mailService.resend(record);
            log.info("Auto retry mail record {} (attempt {})", record.getId(), record.getRetryCount());
        }
    }
}