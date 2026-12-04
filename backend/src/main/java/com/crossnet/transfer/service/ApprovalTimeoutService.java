package com.crossnet.transfer.service;

import com.crossnet.transfer.entity.TaskStatus;
import com.crossnet.transfer.entity.TransferTask;
import com.crossnet.transfer.entity.User;
import com.crossnet.transfer.repository.TransferTaskRepository;
import com.crossnet.transfer.repository.UserRepository;
import com.crossnet.transfer.security.PermissionCodes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;

@Service
public class ApprovalTimeoutService {

    private static final Logger log = LoggerFactory.getLogger(ApprovalTimeoutService.class);

    private final TransferTaskRepository taskRepository;
    private final UserRepository userRepository;
    private final NotificationService notificationService;
    private final TaskEventService taskEventService;
    private final AuditService auditService;

    @Value("${app.approval.reminder-interval-hours:24}")
    private int reminderIntervalHours;

    private ConfigService configService;

    public ApprovalTimeoutService(TransferTaskRepository taskRepository,
                                  UserRepository userRepository,
                                  NotificationService notificationService,
                                  TaskEventService taskEventService,
                                  AuditService auditService) {
        this.taskRepository = taskRepository;
        this.userRepository = userRepository;
        this.notificationService = notificationService;
        this.taskEventService = taskEventService;
        this.auditService = auditService;
    }

    @Autowired
    public void setConfigService(ConfigService configService) {
        this.configService = configService;
    }

    private int reminderIntervalHours() {
        return configService != null
                ? configService.getInt(ConfigService.APPROVAL_REMINDER_INTERVAL_HOURS) : reminderIntervalHours;
    }

    /**
     * 扫描超时待审批任务并发送提醒。C 期改由定时任务调度器（approval-timeout 任务）驱动，
     * 不再自带 @Scheduled；方法保留 public 供 JobHandler 调用。
     */
    @Transactional
    public void scanOverdue() {
        Instant now = Instant.now();
        int intervalHours = reminderIntervalHours();
        List<TransferTask> overdue = taskRepository.findOverduePending(now);
        for (TransferTask task : overdue) {
            if (task.getLastReminderAt() != null
                    && task.getLastReminderAt().isAfter(now.minus(intervalHours, ChronoUnit.HOURS))) {
                continue;
            }
            List<String> emails;
            String approverName;
            if (task.getAssignedApprover() != null) {
                approverName = task.getAssignedApprover().getDisplayName();
                emails = task.getAssignedApprover().getEmail() == null
                        ? List.of() : List.of(task.getAssignedApprover().getEmail());
            } else {
                approverName = "待认领";
                emails = userRepository.findByRolePermissionsCodeAndEnabledTrue(PermissionCodes.TASK_APPROVE).stream()
                        .map(User::getEmail)
                        .filter(Objects::nonNull)
                        .filter(email -> !email.isBlank())
                        .distinct()
                        .toList();
            }
            notificationService.notifyOverdue(task.getId(), task.getTaskNo(), task.getTitle(),
                    approverName, emails, task.getApprovalDueAt());
            task.setLastReminderAt(now);
            taskRepository.save(task);
            taskEventService.record(task, "REMINDER", "system",
                    "审批超时提醒已发送（审批人：" + approverName + "）");
            auditService.recordAnonymous("system", "审批超时提醒",
                    task.getTaskNo() + " 审批超时，已提醒 " + approverName);
            log.info("Overdue reminder sent for task {}", task.getTaskNo());
        }
    }
}