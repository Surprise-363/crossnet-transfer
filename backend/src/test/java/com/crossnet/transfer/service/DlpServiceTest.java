package com.crossnet.transfer.service;

import com.crossnet.transfer.entity.DlpAction;
import com.crossnet.transfer.entity.DlpRule;
import com.crossnet.transfer.entity.DlpSeverity;
import com.crossnet.transfer.entity.ScanStatus;
import com.crossnet.transfer.repository.DlpRuleRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * DLP 规则匹配单测：多规则汇总、非法正则跳过、摘要不含原文、非文本类型跳过。
 */
class DlpServiceTest {

    private static final String PHONE = "13800138000";
    private static final String ID_CARD = "11010519491231002X";

    private final DlpRuleRepository ruleRepository = mock(DlpRuleRepository.class);
    private final ConfigService configService = mock(ConfigService.class);

    private Path tempFile;

    @AfterEach
    void cleanup() throws Exception {
        if (tempFile != null) {
            Files.deleteIfExists(tempFile);
        }
    }

    private DlpService service(boolean enabled) {
        when(configService.getBoolean(ConfigService.DLP_ENABLED)).thenReturn(enabled);
        when(configService.getInt(ConfigService.DLP_EXTRACT_LIMIT_BYTES)).thenReturn(5 * 1024 * 1024);
        return new DlpService(ruleRepository, configService);
    }

    private Path text(String content) throws Exception {
        tempFile = Files.createTempFile("dlp-test-", ".txt");
        Files.writeString(tempFile, content, StandardCharsets.UTF_8);
        return tempFile;
    }

    private DlpRule rule(String name, String pattern, DlpSeverity severity, DlpAction action) {
        DlpRule rule = new DlpRule();
        rule.setName(name);
        rule.setPattern(pattern);
        rule.setSeverity(severity);
        rule.setAction(action);
        rule.setEnabled(true);
        return rule;
    }

    @Test
    void hitsSinglePhoneRuleWithoutLeakingMatchedText() throws Exception {
        when(ruleRepository.findByEnabledTrueOrderByIdAsc())
                .thenReturn(List.of(rule("手机号", "\\b1[3-9]\\d{9}\\b", DlpSeverity.LOW, DlpAction.WARN)));
        Path payload = text("内部备忘：联系电话 " + PHONE + "，请勿外传。");

        DlpScanResult result = service(true).scan(payload, "text/plain");

        assertEquals(ScanStatus.HIT, result.status());
        assertEquals(1, result.matches().size());
        assertEquals("手机号", result.matches().get(0).ruleName());
        assertEquals(1, result.matches().get(0).matchCount());
        assertTrue(result.detail().contains("手机号"));
        assertFalse(result.detail().contains(PHONE), "摘要不得包含匹配原文");
        assertFalse(result.summary().contains(PHONE), "摘要不得包含匹配原文");
    }

    @Test
    void aggregatesMultipleRulesAndSkipsInvalidPattern() throws Exception {
        when(ruleRepository.findByEnabledTrueOrderByIdAsc()).thenReturn(List.of(
                rule("手机号", "\\b1[3-9]\\d{9}\\b", DlpSeverity.LOW, DlpAction.WARN),
                rule("身份证号", "\\b\\d{17}[\\dXx]\\b", DlpSeverity.HIGH, DlpAction.BLOCK),
                rule("坏正则", "(", DlpSeverity.MEDIUM, DlpAction.WARN)));
        Path payload = text("电话 " + PHONE + " 与身份证 " + ID_CARD);

        DlpScanResult result = service(true).scan(payload, "text/plain");

        assertEquals(ScanStatus.HIT, result.status());
        assertEquals(2, result.matches().size());
        assertTrue(result.matches().stream().anyMatch(match -> "身份证号".equals(match.ruleName())
                && "BLOCK".equals(match.action())));
        assertTrue(result.hasBlockingHit());
        assertTrue(result.detail().contains("跳过非法正则 1 条"), result.detail());
        assertFalse(result.detail().contains(PHONE));
        assertFalse(result.detail().contains(ID_CARD));
    }

    @Test
    void allInvalidPatternsSkipsInsteadOfFailing() throws Exception {
        when(ruleRepository.findByEnabledTrueOrderByIdAsc())
                .thenReturn(List.of(rule("坏正则", "[", DlpSeverity.LOW, DlpAction.WARN)));
        Path payload = text("随便一段文本");

        DlpScanResult result = service(true).scan(payload, "text/plain");

        assertEquals(ScanStatus.SKIPPED, result.status());
        assertTrue(result.matches().isEmpty());
    }

    @Test
    void cleanTextHasNoMatch() throws Exception {
        when(ruleRepository.findByEnabledTrueOrderByIdAsc())
                .thenReturn(List.of(rule("手机号", "\\b1[3-9]\\d{9}\\b", DlpSeverity.LOW, DlpAction.WARN)));
        Path payload = text("这里没有任何敏感号码，只有普通说明。");

        DlpScanResult result = service(true).scan(payload, "text/plain");

        assertEquals(ScanStatus.CLEAN, result.status());
        assertTrue(result.matches().isEmpty());
        assertTrue(result.detail().contains("未命中敏感规则"), result.detail());
    }

    @Test
    void binaryMimeIsSkipped() throws Exception {
        when(ruleRepository.findByEnabledTrueOrderByIdAsc())
                .thenReturn(List.of(rule("手机号", "\\b1[3-9]\\d{9}\\b", DlpSeverity.LOW, DlpAction.WARN)));
        Path payload = text("13800138000");

        DlpScanResult result = service(true).scan(payload, "application/octet-stream");

        assertEquals(ScanStatus.SKIPPED, result.status());
        assertTrue(result.detail().contains("不支持文本抽取"));
    }

    @Test
    void disabledFlagSkipsScanning() throws Exception {
        Path payload = text("13800138000");

        DlpScanResult result = service(false).scan(payload, "text/plain");

        assertEquals(ScanStatus.SKIPPED, result.status());
        assertTrue(result.detail().contains("app.dlp.enabled=false"));
    }
}