package com.crossnet.transfer.service;

import com.crossnet.transfer.entity.MailRecord;
import com.crossnet.transfer.entity.MailTemplate;
import com.crossnet.transfer.repository.MailRecordRepository;
import com.crossnet.transfer.repository.MailTemplateRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SuppressWarnings("unchecked")
class MailServiceTest {

    private JavaMailSender mailSender;
    private MailTemplateRepository templateRepository;
    private MailRecordRepository recordRepository;
    private MailService mailService;

    @BeforeEach
    void setUp() {
        mailSender = mock(JavaMailSender.class);
        templateRepository = mock(MailTemplateRepository.class);
        recordRepository = mock(MailRecordRepository.class);
        ObjectProvider<JavaMailSender> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(mailSender);
        AuditService auditService = mock(AuditService.class);
        mailService = new MailService(provider, templateRepository, recordRepository, auditService);
        ReflectionTestUtils.setField(mailService, "enabled", true);
        ReflectionTestUtils.setField(mailService, "from", "no-reply@test.local");
    }

    @Test
    void sendsUsingTemplateAndRecordsSent() {
        MailTemplate template = new MailTemplate();
        template.setCode("SUBMITTED");
        template.setEnabled(true);
        template.setSubject("待审批 ${taskNo}");
        template.setContent("${senderName} 提交了 ${title}");
        when(templateRepository.findByCode("SUBMITTED")).thenReturn(Optional.of(template));

        mailService.send("SUBMITTED", Map.of("taskNo", "XF1", "senderName", "alice", "title", "报表"),
                List.of("a@test.com"), 10L);

        ArgumentCaptor<SimpleMailMessage> message = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender).send(message.capture());
        assertEquals("待审批 XF1", message.getValue().getSubject());
        assertEquals("alice 提交了 报表", message.getValue().getText());

        ArgumentCaptor<MailRecord> record = ArgumentCaptor.forClass(MailRecord.class);
        verify(recordRepository).save(record.capture());
        assertEquals("SENT", record.getValue().getStatus());
        assertEquals("a@test.com", record.getValue().getRecipients());
        assertEquals(10L, record.getValue().getTaskId());
    }

    @Test
    void fallsBackToDefaultTemplateWhenMissing() {
        when(templateRepository.findByCode("SUBMITTED")).thenReturn(Optional.empty());
        mailService.send("SUBMITTED", Map.of("taskNo", "XF2", "senderName", "alice", "title", "报表"),
                List.of("a@test.com"), 11L);

        ArgumentCaptor<SimpleMailMessage> message = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender).send(message.capture());
        assertEquals("【跨网传输】待审批：XF2", message.getValue().getSubject());
    }

    @Test
    void recordsFailedWhenSmtpThrows() {
        when(templateRepository.findByCode("SUBMITTED")).thenReturn(Optional.empty());
        doThrow(new RuntimeException("smtp down")).when(mailSender).send(any(SimpleMailMessage.class));

        mailService.send("SUBMITTED", Map.of("taskNo", "XF3"), List.of("a@test.com"), 12L);

        ArgumentCaptor<MailRecord> record = ArgumentCaptor.forClass(MailRecord.class);
        verify(recordRepository).save(record.capture());
        assertEquals("FAILED", record.getValue().getStatus());
        assertEquals("smtp down", record.getValue().getError());
    }

    @Test
    void disabledSendsNothing() {
        ReflectionTestUtils.setField(mailService, "enabled", false);
        mailService.send("SUBMITTED", Map.of(), List.of("a@test.com"), 13L);
        verify(mailSender, never()).send(any(SimpleMailMessage.class));
        verify(recordRepository, never()).save(any(MailRecord.class));
    }

    @Test
    void disabledTemplateRecordsSkipped() {
        MailTemplate template = new MailTemplate();
        template.setCode("SUBMITTED");
        template.setEnabled(false);
        template.setSubject("s");
        template.setContent("c");
        when(templateRepository.findByCode("SUBMITTED")).thenReturn(Optional.of(template));

        mailService.send("SUBMITTED", Map.of(), List.of("a@test.com"), 14L);

        ArgumentCaptor<MailRecord> record = ArgumentCaptor.forClass(MailRecord.class);
        verify(recordRepository).save(record.capture());
        assertEquals("SKIPPED", record.getValue().getStatus());
    }

    @Test
    void retryResendsFailedRecord() {
        MailRecord failed = new MailRecord();
        failed.setId(1L);
        failed.setTemplateCode("APPROVED");
        failed.setStatus("FAILED");
        failed.setRecipients("a@test.com,b@test.com");
        failed.setSubject("审批通过");
        failed.setBody("body");
        when(recordRepository.findById(1L)).thenReturn(Optional.of(failed));

        mailService.retry(1L);

        verify(mailSender).send(any(SimpleMailMessage.class));
        assertEquals("SENT", failed.getStatus());
    }

    @Test
    void retryRejectsSentRecord() {
        MailRecord sent = new MailRecord();
        sent.setId(2L);
        sent.setStatus("SENT");
        when(recordRepository.findById(2L)).thenReturn(Optional.of(sent));

        assertThrows(com.crossnet.transfer.common.ApiException.class, () -> mailService.retry(2L));
    }

    @Test
    void resendSuccessMarksSentAndClearsNextRetry() {
        ReflectionTestUtils.setField(mailService, "retryIntervalMs", 60000);
        MailRecord record = failedRecord(5L, 2);
        record.setNextRetryAt(Instant.now().minusSeconds(10));

        mailService.resend(record);

        verify(mailSender).send(any(SimpleMailMessage.class));
        assertEquals("SENT", record.getStatus());
        assertNull(record.getError());
        assertNull(record.getNextRetryAt());
        verify(recordRepository).save(record);
    }

    @Test
    void resendFailureIncrementsRetryCountAndBacksOff() {
        ReflectionTestUtils.setField(mailService, "retryIntervalMs", 60000);
        doThrow(new RuntimeException("smtp down")).when(mailSender).send(any(SimpleMailMessage.class));
        MailRecord record = failedRecord(6L, 0);
        Instant before = Instant.now();

        mailService.resend(record);

        assertEquals("FAILED", record.getStatus());
        assertEquals(1, record.getRetryCount());
        assertEquals("smtp down", record.getError());
        assertNotNull(record.getNextRetryAt());
        // 退避 interval * 2^retryCount = 60000 * 2 = 120000ms
        assertTrue(record.getNextRetryAt().isAfter(before.plusMillis(119_000)));
        assertTrue(record.getNextRetryAt().isBefore(before.plusMillis(130_000)));
    }

    @Test
    void resendBackoffCapsAtOneHour() {
        ReflectionTestUtils.setField(mailService, "retryIntervalMs", 60000);
        doThrow(new RuntimeException("smtp down")).when(mailSender).send(any(SimpleMailMessage.class));
        MailRecord record = failedRecord(7L, 9);
        Instant before = Instant.now();

        mailService.resend(record);

        assertEquals(10, record.getRetryCount());
        assertNotNull(record.getNextRetryAt());
        // 60000 * 2^10 远超 1h，应被封顶到 3600000ms
        assertTrue(record.getNextRetryAt().isAfter(before.plusMillis(3_599_000)));
        assertTrue(record.getNextRetryAt().isBefore(before.plusMillis(3_601_000)));
    }

    @Test
    void sendFailedSchedulesNextRetry() {
        ReflectionTestUtils.setField(mailService, "retryIntervalMs", 60000);
        when(templateRepository.findByCode("SUBMITTED")).thenReturn(Optional.empty());
        doThrow(new RuntimeException("smtp down")).when(mailSender).send(any(SimpleMailMessage.class));

        mailService.send("SUBMITTED", Map.of("taskNo", "XF9"), List.of("a@test.com"), 20L);

        ArgumentCaptor<MailRecord> record = ArgumentCaptor.forClass(MailRecord.class);
        verify(recordRepository).save(record.capture());
        assertEquals("FAILED", record.getValue().getStatus());
        assertEquals(0, record.getValue().getRetryCount());
        assertNotNull(record.getValue().getNextRetryAt());
    }

    private MailRecord failedRecord(Long id, int retryCount) {
        MailRecord record = new MailRecord();
        record.setId(id);
        record.setTemplateCode("APPROVED");
        record.setStatus("FAILED");
        record.setRetryCount(retryCount);
        record.setRecipients("a@test.com");
        record.setSubject("审批通过");
        record.setBody("body");
        return record;
    }
}