package com.crossnet.transfer.service;

import com.crossnet.transfer.common.ApiException;
import com.crossnet.transfer.dto.CreateSecurityLevelRequest;
import com.crossnet.transfer.dto.SecurityLevelDto;
import com.crossnet.transfer.dto.SecurityLevelOptionDto;
import com.crossnet.transfer.dto.UpdateSecurityLevelRequest;
import com.crossnet.transfer.entity.SecurityLevel;
import com.crossnet.transfer.repository.SecurityLevelRepository;
import com.crossnet.transfer.repository.TransferBatchRepository;
import com.crossnet.transfer.repository.TransferTaskRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 密级配置与解析。
 *
 * 解析规则：创建任务/批次未指定密级时取 ConfigService `app.security.default-level`（默认 B），
 * 且必须存在并启用；任务只持久化 code 快照，密级后续改名/停用不影响历史任务展示（名称回退 code）。
 */
@Service
public class SecurityLevelService {

    /** 内置默认密级编码（未显式配置时使用）。 */
    public static final String DEFAULT_LEVEL_CODE = "B";

    private final SecurityLevelRepository levelRepository;
    private final TransferTaskRepository taskRepository;
    private final TransferBatchRepository batchRepository;
    private final FlowService flowService;
    private final ConfigService configService;
    private final AuditService auditService;

    public SecurityLevelService(SecurityLevelRepository levelRepository,
                                TransferTaskRepository taskRepository,
                                TransferBatchRepository batchRepository,
                                FlowService flowService,
                                ConfigService configService,
                                AuditService auditService) {
        this.levelRepository = levelRepository;
        this.taskRepository = taskRepository;
        this.batchRepository = batchRepository;
        this.flowService = flowService;
        this.configService = configService;
        this.auditService = auditService;
    }

    /** 已登录用户可选密级（启用，按 sortOrder 升序）。 */
    @Transactional(readOnly = true)
    public List<SecurityLevelOptionDto> listEnabled() {
        return levelRepository.findByEnabledTrueOrderBySortOrderAscIdAsc().stream()
                .map(level -> new SecurityLevelOptionDto(level.getCode(), level.getName(),
                        level.getSortOrder(), level.getRetentionDays()))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<SecurityLevelDto> list() {
        return levelRepository.findAllByOrderBySortOrderAscIdAsc().stream()
                .map(SecurityLevelService::toDto)
                .toList();
    }

    @Transactional
    public SecurityLevelDto create(CreateSecurityLevelRequest request) {
        String code = request.code().trim();
        if (levelRepository.existsByCode(code)) {
            throw ApiException.conflict("密级编码已存在：" + code);
        }
        SecurityLevel level = new SecurityLevel();
        level.setCode(code);
        level.setName(request.name().trim());
        level.setSortOrder(request.sortOrder() == null ? 0 : request.sortOrder());
        level.setDescription(trimToNull(request.description()));
        level.setRetentionDays(request.retentionDays() == null ? 0 : request.retentionDays());
        level.setSecureDelete(Boolean.TRUE.equals(request.secureDelete()));
        level.setDefaultFlowCode(resolveDefaultFlow(request.defaultFlowCode()));
        level.setEnabled(request.enabled() == null || request.enabled());
        level.setBuiltin(false);
        levelRepository.save(level);
        auditService.record("创建密级", "SECURITY_LEVEL", level.getId(),
                "创建密级 " + code + "（留存 " + level.getRetentionDays() + " 天，安全擦除："
                        + level.isSecureDelete() + "）");
        return toDto(level);
    }

    @Transactional
    public SecurityLevelDto update(Long id, UpdateSecurityLevelRequest request) {
        SecurityLevel level = requireLevel(id);
        String name = request.name().trim();
        String flowCode = resolveDefaultFlow(request.defaultFlowCode());
        if (request.enabled() != null && !request.enabled() && isDefaultLevel(level.getCode())) {
            throw ApiException.badRequest("默认密级不允许停用，请先调整 app.security.default-level");
        }
        level.setName(name);
        if (request.sortOrder() != null) {
            level.setSortOrder(request.sortOrder());
        }
        level.setDescription(trimToNull(request.description()));
        if (request.retentionDays() != null) {
            level.setRetentionDays(request.retentionDays());
        }
        if (request.secureDelete() != null) {
            level.setSecureDelete(request.secureDelete());
        }
        level.setDefaultFlowCode(flowCode);
        if (request.enabled() != null) {
            level.setEnabled(request.enabled());
        }
        levelRepository.save(level);
        auditService.record("修改密级", "SECURITY_LEVEL", level.getId(),
                "更新密级 " + level.getCode() + "（留存 " + level.getRetentionDays() + " 天，启用："
                        + level.isEnabled() + "）");
        return toDto(level);
    }

    @Transactional
    public void delete(Long id) {
        SecurityLevel level = requireLevel(id);
        if (level.isBuiltin()) {
            throw ApiException.badRequest("内置密级不允许删除");
        }
        if (isDefaultLevel(level.getCode())) {
            throw ApiException.badRequest("默认密级不允许删除，请先调整 app.security.default-level");
        }
        if (taskRepository.existsBySecurityLevelCode(level.getCode())
                || batchRepository.existsBySecurityLevelCode(level.getCode())) {
            throw ApiException.conflict("密级已被传输任务引用，无法删除");
        }
        levelRepository.delete(level);
        auditService.record("删除密级", "SECURITY_LEVEL", id, "删除密级 " + level.getCode());
    }

    /**
     * 创建任务/批次时解析密级：未指定取系统默认密级；必须存在且启用。
     */
    @Transactional(readOnly = true)
    public SecurityLevel resolveForCreate(String code) {
        String requested = code == null || code.isBlank() ? defaultLevelCode() : code.trim();
        SecurityLevel level = levelRepository.findByCode(requested)
                .orElseThrow(() -> ApiException.badRequest("密级不存在：" + requested));
        if (!level.isEnabled()) {
            throw ApiException.badRequest("密级已停用：" + requested);
        }
        return level;
    }

    /** 密级展示名；未配置或已删除时回退 code。 */
    @Transactional(readOnly = true)
    public String levelName(String code) {
        if (code == null || code.isBlank()) {
            return null;
        }
        return levelRepository.findByCode(code).map(SecurityLevel::getName).orElse(code);
    }

    /** 该密级是否要求安全擦除（历史明文文件留存清理时用于尽力覆写）；未配置时按默认密级判断。 */
    @Transactional(readOnly = true)
    public boolean isSecureDelete(String code) {
        String resolved = code == null || code.isBlank() ? defaultLevelCode() : code.trim();
        return levelRepository.findByCode(resolved).map(SecurityLevel::isSecureDelete).orElse(false);
    }

    public String defaultLevelCode() {
        String configured = configService == null ? null : configService.get(ConfigService.SECURITY_DEFAULT_LEVEL);
        return configured == null || configured.isBlank() ? DEFAULT_LEVEL_CODE : configured.trim();
    }

    private boolean isDefaultLevel(String code) {
        return defaultLevelCode().equalsIgnoreCase(code);
    }

    private SecurityLevel requireLevel(Long id) {
        return levelRepository.findById(id)
                .orElseThrow(() -> ApiException.notFound("密级不存在"));
    }

    /** 默认审批流编码：空值表示回退系统默认；非空必须存在且启用。 */
    private String resolveDefaultFlow(String defaultFlowCode) {
        String normalized = trimToNull(defaultFlowCode);
        if (normalized != null) {
            flowService.assertSelectable(normalized);
        }
        return normalized;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    public static SecurityLevelDto toDto(SecurityLevel level) {
        return new SecurityLevelDto(level.getId(), level.getCode(), level.getName(), level.getSortOrder(),
                level.getDescription(), level.getRetentionDays(), level.isSecureDelete(),
                level.getDefaultFlowCode(), level.isEnabled(), level.isBuiltin());
    }
}