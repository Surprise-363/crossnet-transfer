package com.crossnet.transfer.service;

import com.crossnet.transfer.entity.MailRecord;
import com.crossnet.transfer.repository.MailRecordRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MailRetryServiceTest {

    private MailRecordRepository recordRepository;
    private MailService mailService;
    private ConfigService configService;
    private MailRetryService service;

    @BeforeEach
    void setUp() {
        recordRepository = mock(MailRecordRepository.class);
        mailService = mock(MailService.class);
        configService = mock(ConfigService.class);
        service = new MailRetryService(recordRepository, mailService, configService);
    }

    @Test
    void retryDueResendsDueFailedRecord() {
        when(configService.getInt(ConfigService.NOTIFY_RETRY_MAX_ATTEMPTS)).thenReturn(3);
        MailRecord record = new MailRecord();
        record.setId(1L);
        record.setStatus("FAILED");
        record.setRetryCount(0);
        record.setNextRetryAt(Instant.now().minusSeconds(5));
        when(recordRepository.findRetryDue(eq(3), any())).thenReturn(List.of(record));

        service.retryDue();

        verify(mailService).resend(record);
    }

    @Test
    void retryDueSkipsRecordAtAttemptLimit() {
        when(configService.getInt(ConfigService.NOTIFY_RETRY_MAX_ATTEMPTS)).thenReturn(3);
        MailRecord exhausted = new MailRecord();
        exhausted.setId(2L);
        exhausted.setStatus("FAILED");
        exhausted.setRetryCount(3);
        when(recordRepository.findRetryDue(eq(3), any())).thenReturn(List.of(exhausted));

        service.retryDue();

        verify(mailService, never()).resend(any());
    }

    @Test
    void retryDueDisabledWhenMaxAttemptsZero() {
        when(configService.getInt(ConfigService.NOTIFY_RETRY_MAX_ATTEMPTS)).thenReturn(0);

        service.retryDue();

        verify(recordRepository, never()).findRetryDue(anyInt(), any());
        verify(mailService, never()).resend(any());
    }
}