package com.crossnet.transfer.service;

import com.crossnet.transfer.common.ApiException;
import com.crossnet.transfer.common.PageResult;
import com.crossnet.transfer.dto.MailRecordDto;
import com.crossnet.transfer.dto.MailTemplateDto;
import com.crossnet.transfer.dto.UpdateMailTemplateRequest;
import com.crossnet.transfer.entity.MailRecord;
import com.crossnet.transfer.entity.MailTemplate;
import com.crossnet.transfer.repository.MailRecordRepository;
import com.crossnet.transfer.repository.MailTemplateRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class MailService {

    private static final Logger log = LoggerFactory.getLogger(MailService.class);

    public record DefaultTemplate(String name, String subject, String content) {
    }

    private static final Map<String, DefaultTemplate> DEFAULTS = new LinkedHashMap<>();

    static {
        DEFAULTS.put("SUBMITTED", new DefaultTemplate("待审批通知",
                "【跨网传输】待审批：${taskNo}",
                "发送人 ${senderName} 提交了跨网传输申请。\n\n任务编号：${taskNo}\n标题：${title}\n\n请登录系统完成审批。"));
        DEFAULTS.put("APPROVED", new DefaultTemplate("审批通过通知",
                "【跨网传输】审批通过：${taskNo}",
                "任务 ${taskNo}（${title}）已审批通过，文件已摆渡至接收侧。${comment}\n\n发送人：${senderName}\n接收人：${receiverName}"));
        DEFAULTS.put("REJECTED", new DefaultTemplate("审批驳回通知",
                "【跨网传输】申请被驳回：${taskNo}",
                "任务 ${taskNo}（${title}）被驳回。\n驳回原因：${comment}\n\n请登录系统修改后重新提交。"));
        DEFAULTS.put("RECEIVED", new DefaultTemplate("文件接收通知",
                "【跨网传输】文件已接收：${taskNo}",
                "任务 ${taskNo}（${title}）已被 ${receiverName} 接收下载。\n\n发送人：${senderName}"));
        DEFAULTS.put("DELEGATED", new DefaultTemplate("审批转交通知",
                "【跨网传输】转审：${taskNo}",
                "任务 ${taskNo}（${title}）已由 ${fromName} 转交给您审批。${comment}\n\n请登录系统处理。"));
        DEFAULTS.put("OVERDUE", new DefaultTemplate("审批超时提醒",
                "【跨网传输】审批超时提醒：${taskNo}",
                "任务 ${taskNo}（${title}）已超过审批截止时间 ${deadline}，请尽快处理。"));
    }

    private final ObjectProvider<JavaMailSender> mailSenderProvider;
    private final MailTemplateRepository templateRepository;
    private final MailRecordRepository recordRepository;
    private final AuditService auditService;

    @Value("${app.notify.enabled:false}")
    private boolean enabled;

    @Value("${app.notify.from:no-reply@crossnet.local}")
    private String from;

    @Value("${app.notify.retry.interval-ms:60000}")
    private int retryIntervalMs;

    private ConfigService configService;

    public MailService(ObjectProvider<JavaMailSender> mailSenderProvider,
                       MailTemplateRepository templateRepository,
                       MailRecordRepository recordRepository,
                       AuditService auditService) {
        this.mailSenderProvider = mailSenderProvider;
        this.templateRepository = templateRepository;
        this.recordRepository = recordRepository;
        this.auditService = auditService;
    }

    @Autowired
    public void setConfigService(ConfigService configService) {
        this.configService = configService;
    }

    private boolean notifyEnabled() {
        return configService != null ? configService.getBoolean(ConfigService.NOTIFY_ENABLED) : enabled;
    }

    private String notifyFrom() {
        return configService != null ? configService.get(ConfigService.NOTIFY_FROM) : from;
    }

    private int retryIntervalMs() {
        return configService != null ? configService.getInt(ConfigService.NOTIFY_RETRY_INTERVAL_MS) : retryIntervalMs;
    }

    public static Map<String, DefaultTemplate> defaultTemplates() {
        return DEFAULTS;
    }

    @Transactional
    public void send(String code, Map<String, String> variables, List<String> recipients, Long taskId) {
        if (!notifyEnabled()) {
            return;
        }
        Set<String> targets = normalize(recipients);
        if (targets.isEmpty()) {
            return;
        }
        MailTemplate template = templateRepository.findByCode(code).orElse(null);
        if (template != null && !template.isEnabled()) {
            saveRecord(code, taskId, targets, template.getSubject(), template.getContent(), "SKIPPED", "模板已停用");
            return;
        }
        DefaultTemplate fallback = DEFAULTS.get(code);
        String subjectSource = template != null ? template.getSubject() : (fallback == null ? code : fallback.subject());
        String contentSource = template != null ? template.getContent() : (fallback == null ? "" : fallback.content());
        String subject = render(subjectSource, variables);
        String body = render(contentSource, variables);

        String error = dispatch(targets, subject, body);
        saveRecord(code, taskId, targets, subject, body, error == null ? "SENT" : "FAILED", error);
    }

    @Transactional
    public MailRecordDto retry(Long recordId) {
        MailRecord record = recordRepository.findById(recordId)
                .orElseThrow(() -> ApiException.notFound("邮件记录不存在"));
        if (!"FAILED".equals(record.getStatus())) {
            throw ApiException.badRequest("仅发送失败的记录可以重发");
        }
        // 人工重发重置自动重试计数，便于重新进入自动重发队列。
        record.setRetryCount(0);
        record.setNextRetryAt(null);
        resend(record);
        auditService.record("重发邮件", "MAIL_RECORD", record.getId(), "重发 " + record.getTemplateCode());
        return MailRecordDto.from(record);
    }

    /**
     * 复用 dispatch 重发一条记录：成功→SENT 并清空下次重试时间；
     * 失败→FAILED，retryCount+1，nextRetryAt 按 interval*2^retryCount 退避（上限 1 小时）。
     */
    @Transactional
    public MailRecord resend(MailRecord record) {
        Set<String> targets = parseRecipients(record.getRecipients());
        String error = targets.isEmpty() ? "收件人为空" : dispatch(targets, record.getSubject(), record.getBody());
        if (error == null) {
            record.setStatus("SENT");
            record.setError(null);
            record.setNextRetryAt(null);
        } else {
            record.setStatus("FAILED");
            record.setError(error);
            record.setRetryCount(record.getRetryCount() + 1);
            long interval = retryIntervalMs();
            long delay = Math.min(interval * (1L << Math.min(record.getRetryCount(), 30)), 3_600_000L);
            record.setNextRetryAt(Instant.now().plusMillis(delay));
        }
        recordRepository.save(record);
        return record;
    }

    @Transactional(readOnly = true)
    public List<MailTemplateDto> templates() {
        return templateRepository.findAllByOrderByIdAsc().stream().map(MailTemplateDto::from).toList();
    }

    @Transactional
    public MailTemplateDto updateTemplate(Long id, UpdateMailTemplateRequest request) {
        MailTemplate template = templateRepository.findById(id)
                .orElseThrow(() -> ApiException.notFound("邮件模板不存在"));
        template.setSubject(request.subject().trim());
        template.setContent(request.content());
        if (request.enabled() != null) {
            template.setEnabled(request.enabled());
        }
        templateRepository.save(template);
        auditService.record("修改邮件模板", "MAIL_TEMPLATE", template.getId(), template.getCode());
        return MailTemplateDto.from(template);
    }

    @Transactional(readOnly = true)
    public PageResult<MailRecordDto> records(String status, String keyword, int page, int size) {
        int safePage = Math.max(page, 1);
        int safeSize = Math.min(Math.max(size, 1), 100);
        String statusFilter = status == null ? "" : status.trim().toUpperCase();
        Page<MailRecord> result = recordRepository.search(statusFilter,
                keyword == null ? "" : keyword.trim(),
                PageRequest.of(safePage - 1, safeSize, Sort.by(Sort.Direction.DESC, "createdAt")));
        return new PageResult<>(result.getContent().stream().map(MailRecordDto::from).toList(),
                result.getTotalElements(), safePage, safeSize);
    }

    private Set<String> normalize(List<String> recipients) {
        Set<String> targets = new LinkedHashSet<>();
        for (String recipient : recipients) {
            if (recipient == null) {
                continue;
            }
            for (String part : recipient.split(",")) {
                if (!part.isBlank()) {
                    targets.add(part.trim());
                }
            }
        }
        return targets;
    }

    private String dispatch(Set<String> targets, String subject, String body) {
        JavaMailSender sender = mailSenderProvider.getIfAvailable();
        if (sender == null) {
            return "邮件发送器未配置";
        }
        try {
            SimpleMailMessage message = new SimpleMailMessage();
            message.setFrom(notifyFrom());
            message.setTo(targets.toArray(String[]::new));
            message.setSubject(subject);
            message.setText(body);
            sender.send(message);
            log.info("Mail sent: {} -> {}", subject, targets);
            return null;
        } catch (RuntimeException ex) {
            log.warn("Mail send failed '{}': {}", subject, ex.getMessage());
            String message = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
            return message.length() > 480 ? message.substring(0, 480) : message;
        }
    }

    private void saveRecord(String code, Long taskId, Set<String> targets, String subject, String body,
                            String status, String error) {
        MailRecord record = new MailRecord();
        record.setTemplateCode(code);
        record.setTaskId(taskId);
        record.setRecipients(String.join(",", targets));
        record.setSubject(subject);
        record.setBody(body);
        record.setStatus(status);
        record.setError(error);
        if ("FAILED".equals(status)) {
            record.setNextRetryAt(Instant.now().plusMillis(retryIntervalMs()));
        }
        recordRepository.save(record);
    }

    private Set<String> parseRecipients(String recipients) {
        Set<String> targets = new LinkedHashSet<>();
        if (recipients != null) {
            for (String part : recipients.split(",")) {
                if (!part.isBlank()) {
                    targets.add(part.trim());
                }
            }
        }
        return targets;
    }

    private String render(String template, Map<String, String> variables) {
        String result = template == null ? "" : template;
        if (variables == null) {
            return result;
        }
        for (Map.Entry<String, String> entry : variables.entrySet()) {
            String value = entry.getValue() == null ? "" : entry.getValue();
            result = result.replace("${" + entry.getKey() + "}", value);
        }
        return result;
    }
}