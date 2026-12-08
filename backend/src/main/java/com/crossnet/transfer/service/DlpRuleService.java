package com.crossnet.transfer.service;

import com.crossnet.transfer.common.ApiException;
import com.crossnet.transfer.dto.CreateDlpRuleRequest;
import com.crossnet.transfer.dto.DlpRuleDto;
import com.crossnet.transfer.dto.DlpTestResultDto;
import com.crossnet.transfer.dto.UpdateDlpRuleRequest;
import com.crossnet.transfer.entity.DlpAction;
import com.crossnet.transfer.entity.DlpRule;
import com.crossnet.transfer.entity.DlpSeverity;
import com.crossnet.transfer.repository.DlpRuleRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * DLP 规则库管理（admin:access）。
 * 规则可创建/修改/删除并即时生效；所有变更写审计。正则必须可编译，测试接口只返回是否匹配与次数。
 */
@Service
public class DlpRuleService {

    private static final int MAX_TEST_MATCHES = 10000;

    private final DlpRuleRepository ruleRepository;
    private final DlpService dlpService;
    private final AuditService auditService;

    public DlpRuleService(DlpRuleRepository ruleRepository, DlpService dlpService, AuditService auditService) {
        this.ruleRepository = ruleRepository;
        this.dlpService = dlpService;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public List<DlpRuleDto> list() {
        return ruleRepository.findAllByOrderByIdAsc().stream().map(DlpRuleService::toDto).toList();
    }

    @Transactional
    public DlpRuleDto create(CreateDlpRuleRequest request) {
        String name = request.name().trim();
        if (ruleRepository.existsByName(name)) {
            throw ApiException.conflict("规则名已存在：" + name);
        }
        String pattern = assertPattern(request.pattern());
        DlpRule rule = new DlpRule();
        rule.setName(name);
        rule.setPattern(pattern);
        rule.setSeverity(parseSeverity(request.severity()));
        rule.setAction(parseAction(request.action()));
        rule.setEnabled(request.enabled() == null || request.enabled());
        rule.setDescription(trimToNull(request.description()));
        ruleRepository.save(rule);
        auditService.record("创建 DLP 规则", "DLP_RULE", rule.getId(),
                "创建规则 " + name + "（" + rule.getSeverity() + "/" + rule.getAction()
                        + (rule.isEnabled() ? "，启用" : "，停用") + "）");
        return toDto(rule);
    }

    @Transactional
    public DlpRuleDto update(Long id, UpdateDlpRuleRequest request) {
        DlpRule rule = requireRule(id);
        String name = request.name().trim();
        if (ruleRepository.existsByNameAndIdNot(name, id)) {
            throw ApiException.conflict("规则名已存在：" + name);
        }
        String pattern = assertPattern(request.pattern());
        rule.setName(name);
        rule.setPattern(pattern);
        rule.setSeverity(parseSeverity(request.severity()));
        rule.setAction(parseAction(request.action()));
        if (request.enabled() != null) {
            rule.setEnabled(request.enabled());
        }
        rule.setDescription(trimToNull(request.description()));
        ruleRepository.save(rule);
        auditService.record("修改 DLP 规则", "DLP_RULE", rule.getId(),
                "更新规则 " + name + "（" + rule.getSeverity() + "/" + rule.getAction()
                        + (rule.isEnabled() ? "，启用" : "，停用") + "）");
        return toDto(rule);
    }

    @Transactional
    public void delete(Long id) {
        DlpRule rule = requireRule(id);
        ruleRepository.delete(rule);
        auditService.record("删除 DLP 规则", "DLP_RULE", id, "删除规则 " + rule.getName());
    }

    /** 正则在线测试：非法正则返回 400；样例文本仅在内存中匹配，不返回命中内容。 */
    @Transactional(readOnly = true)
    public DlpTestResultDto test(String rawPattern, String sample) {
        Pattern pattern = compile(rawPattern);
        long count = dlpService.countMatches(pattern, sample == null ? "" : sample);
        int capped = (int) Math.min(count, MAX_TEST_MATCHES);
        return new DlpTestResultDto(capped > 0, capped);
    }

    private String assertPattern(String rawPattern) {
        compile(rawPattern);
        return rawPattern.trim();
    }

    private Pattern compile(String rawPattern) {
        String pattern = rawPattern == null ? "" : rawPattern.trim();
        if (pattern.isEmpty()) {
            throw ApiException.badRequest("正则表达式不能为空");
        }
        try {
            return Pattern.compile(pattern);
        } catch (PatternSyntaxException ex) {
            throw ApiException.badRequest("正则表达式不合法：" + ex.getDescription());
        }
    }

    private DlpSeverity parseSeverity(String value) {
        if (value == null || value.isBlank()) {
            return DlpSeverity.LOW;
        }
        try {
            return DlpSeverity.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw ApiException.badRequest("严重级别仅支持 LOW/MEDIUM/HIGH");
        }
    }

    private DlpAction parseAction(String value) {
        if (value == null || value.isBlank()) {
            return DlpAction.WARN;
        }
        try {
            return DlpAction.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw ApiException.badRequest("处置动作仅支持 WARN/BLOCK");
        }
    }

    private DlpRule requireRule(Long id) {
        return ruleRepository.findById(id)
                .orElseThrow(() -> ApiException.notFound("DLP 规则不存在"));
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    public static DlpRuleDto toDto(DlpRule rule) {
        return new DlpRuleDto(rule.getId(), rule.getName(), rule.getPattern(),
                rule.getSeverity().name(), rule.getAction().name(), rule.isEnabled(),
                rule.getDescription(), rule.getCreatedAt(), rule.getUpdatedAt());
    }
}