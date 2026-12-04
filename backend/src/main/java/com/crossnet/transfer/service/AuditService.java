package com.crossnet.transfer.service;

import com.crossnet.transfer.common.PageResult;
import com.crossnet.transfer.dto.AuditLogDto;
import com.crossnet.transfer.entity.AuditLog;
import com.crossnet.transfer.entity.User;
import com.crossnet.transfer.repository.AuditLogRepository;
import com.crossnet.transfer.security.CustomUserDetails;
import com.crossnet.transfer.security.CurrentUser;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@Service
public class AuditService {

    private static final Logger log = LoggerFactory.getLogger(AuditService.class);

    private final AuditLogRepository auditLogRepository;

    public AuditService(AuditLogRepository auditLogRepository) {
        this.auditLogRepository = auditLogRepository;
    }

    public void record(String action, String targetType, Long targetId, String detail) {
        try {
            CustomUserDetails user = CurrentUser.get();
            save(user.getId(), user.getUsername(), action, targetType, targetId, detail);
        } catch (RuntimeException ex) {
            log.warn("Failed to write audit log: {}", ex.getMessage());
        }
    }

    public void recordFor(User user, String action, String targetType, Long targetId, String detail) {
        try {
            save(user.getId(), user.getUsername(), action, targetType, targetId, detail);
        } catch (RuntimeException ex) {
            log.warn("Failed to write audit log: {}", ex.getMessage());
        }
    }

    public void recordAnonymous(String username, String action, String detail) {
        try {
            save(null, username, action, null, null, detail);
        } catch (RuntimeException ex) {
            log.warn("Failed to write audit log: {}", ex.getMessage());
        }
    }

    private void save(Long userId, String username, String action, String targetType, Long targetId, String detail) {
        AuditLog entry = new AuditLog();
        entry.setUserId(userId);
        entry.setUsername(username);
        entry.setAction(action);
        entry.setTargetType(targetType);
        entry.setTargetId(targetId);
        entry.setDetail(detail);
        entry.setIp(clientIp());
        auditLogRepository.save(entry);
    }

    public PageResult<AuditLogDto> query(String keyword, int page, int size) {
        int safePage = Math.max(page, 1);
        int safeSize = Math.min(Math.max(size, 1), 100);
        String kw = keyword == null ? "" : keyword.trim();
        Page<AuditLog> result = auditLogRepository.search(kw,
                PageRequest.of(safePage - 1, safeSize, Sort.by(Sort.Direction.DESC, "createdAt")));
        return new PageResult<>(result.getContent().stream().map(AuditLogDto::from).toList(),
                result.getTotalElements(), safePage, safeSize);
    }

    private String clientIp() {
        try {
            var attributes = RequestContextHolder.getRequestAttributes();
            if (attributes instanceof ServletRequestAttributes servletAttributes) {
                HttpServletRequest request = servletAttributes.getRequest();
                String forwarded = request.getHeader("X-Forwarded-For");
                if (forwarded != null && !forwarded.isBlank()) {
                    return forwarded.split(",")[0].trim();
                }
                return request.getRemoteAddr();
            }
        } catch (RuntimeException ignored) {
        }
        return null;
    }
}