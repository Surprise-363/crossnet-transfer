package com.crossnet.transfer.service;

import com.crossnet.transfer.entity.DlpRule;
import com.crossnet.transfer.entity.ScanStatus;
import com.crossnet.transfer.repository.DlpRuleRepository;
import org.apache.tika.Tika;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.metadata.TikaCoreProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import java.util.stream.Collectors;

/**
 * DLP 敏感信息检测：对合片后的明文 payload 用 Tika 抽取文本（仅文本/文档类型，不解析图片、无 OCR），
 * 再逐条匹配启用规则，返回命中规则名/级别/次数摘要——绝不保存、返回或记录匹配到的原文。
 *
 * 全局开关 app.dlp.enabled（默认 true）；抽取上限 app.dlp.extract-limit-bytes（默认 5MB，超出部分不抽取）；
 * 超时或类型不可抽取 → SKIPPED（不阻断流程）。
 */
@Service
public class DlpService {

    private static final Logger log = LoggerFactory.getLogger(DlpService.class);

    /** 单文件最多抽取的字符数（防止解析器占用过多内存）。 */
    private static final int MAX_TEXT_CHARS = 1_000_000;
    /** 文本抽取超时（毫秒）；超时按 SKIPPED 处理。 */
    private static final long EXTRACT_TIMEOUT_MS = 15_000;
    /** 单条规则最多统计的命中次数（防灾难性回溯后仍计数爆炸）。 */
    private static final int MAX_MATCHES_PER_RULE = 10_000;
    private static final int MAX_DETAIL = 2000;

    /** 可抽取文本的 MIME（前缀 text/ 之外的白名单）；其余类型直接 SKIPPED。 */
    private static final Set<String> TEXTUAL_MIMES = Set.of(
            "application/pdf",
            "application/rtf",
            "application/json",
            "application/xml",
            "application/csv",
            "application/msword",
            "application/vnd.ms-excel",
            "application/vnd.ms-powerpoint",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            "application/vnd.oasis.opendocument.text",
            "application/vnd.oasis.opendocument.spreadsheet");

    private final DlpRuleRepository ruleRepository;
    private final ConfigService configService;
    private final Tika tika = new Tika();

    public DlpService(DlpRuleRepository ruleRepository, ConfigService configService) {
        this.ruleRepository = ruleRepository;
        this.configService = configService;
    }

    public boolean enabled() {
        return configService.getBoolean(ConfigService.DLP_ENABLED);
    }

    /**
     * @param payload  明文文件
     * @param mimeType Tika 检测出的真实类型；不支持的二进制类型直接跳过，避免把随机字节当文本误报
     */
    public DlpScanResult scan(Path payload, String mimeType) {
        if (!enabled()) {
            return DlpScanResult.of(ScanStatus.SKIPPED, "DLP 已禁用（app.dlp.enabled=false）");
        }
        if (payload == null || !Files.isRegularFile(payload)) {
            return DlpScanResult.of(ScanStatus.ERROR, "待检测文件不存在");
        }
        List<DlpRule> rules;
        try {
            rules = ruleRepository.findByEnabledTrueOrderByIdAsc();
        } catch (RuntimeException ex) {
            log.warn("加载 DLP 规则失败：{}", ex.getMessage());
            return DlpScanResult.of(ScanStatus.ERROR, "加载 DLP 规则失败");
        }
        if (rules.isEmpty()) {
            return DlpScanResult.of(ScanStatus.CLEAN, "没有启用中的 DLP 规则");
        }
        if (!extractable(mimeType)) {
            return DlpScanResult.of(ScanStatus.SKIPPED,
                    "类型 " + (mimeType == null ? "未知" : mimeType) + " 不支持文本抽取（当前无 OCR/图片识别）");
        }
        long limit = limitBytes();
        boolean truncated;
        String text;
        try {
            truncated = Files.size(payload) > limit;
            text = extractWithTimeout(payload, limit);
        } catch (TimeoutException ex) {
            return DlpScanResult.of(ScanStatus.SKIPPED, "文本抽取超时（>" + EXTRACT_TIMEOUT_MS + "ms），已跳过 DLP");
        } catch (Exception ex) {
            log.warn("DLP 文本抽取失败：{}", ex.getMessage());
            return DlpScanResult.of(ScanStatus.SKIPPED, "文本抽取失败，已跳过 DLP：" + brief(ex));
        }
        if (text == null || text.isBlank()) {
            return DlpScanResult.of(ScanStatus.CLEAN, "未抽取到可用文本");
        }

        List<DlpScanResult.DlpMatch> matches = new ArrayList<>();
        int invalidRules = 0;
        for (DlpRule rule : rules) {
            Pattern pattern;
            try {
                pattern = Pattern.compile(rule.getPattern());
            } catch (PatternSyntaxException ex) {
                invalidRules++;
                continue;
            }
            long count = countMatches(pattern, text);
            if (count > 0) {
                matches.add(new DlpScanResult.DlpMatch(rule.getName(), rule.getSeverity().name(),
                        rule.getAction().name(), count));
            }
        }
        if (matches.isEmpty() && invalidRules == rules.size()) {
            return DlpScanResult.of(ScanStatus.SKIPPED, "全部 DLP 规则正则非法，已跳过");
        }

        StringBuilder detail = new StringBuilder();
        if (matches.isEmpty()) {
            detail.append("未命中敏感规则（检测 ").append(rules.size() - invalidRules).append(" 条规则）");
        } else {
            detail.append("命中 ").append(matches.size()).append(" 条规则：")
                    .append(matches.stream()
                            .map(match -> match.ruleName() + "(" + match.severity() + ")×" + match.matchCount())
                            .collect(Collectors.joining("，")));
        }
        if (invalidRules > 0) {
            detail.append("；跳过非法正则 ").append(invalidRules).append(" 条");
        }
        if (truncated) {
            detail.append("；文件超过抽取上限，仅检测前 ").append(limit).append(" 字节");
        }
        String summary = truncate(detail.toString(), MAX_DETAIL);
        return new DlpScanResult(matches.isEmpty() ? ScanStatus.CLEAN : ScanStatus.HIT, summary, matches);
    }

    /** 规则测试（管理端在线验证）：返回是否匹配与匹配次数，不返回匹配内容。 */
    public long countMatches(Pattern pattern, String text) {
        Matcher matcher = pattern.matcher(text);
        long count = 0;
        while (matcher.find() && count < MAX_MATCHES_PER_RULE) {
            count++;
        }
        return count;
    }

    /** 仅文本类型或白名单文档类型参与抽取；未知/二进制类型跳过，避免误报。 */
    static boolean extractable(String mimeType) {
        if (mimeType == null || mimeType.isBlank()) {
            return false;
        }
        String normalized = mimeType.toLowerCase(Locale.ROOT).split(";")[0].trim();
        return normalized.startsWith("text/") || TEXTUAL_MIMES.contains(normalized);
    }

    private String extractWithTimeout(Path payload, long limit) throws Exception {
        ExecutorService executor = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "dlp-text-extract");
            thread.setDaemon(true);
            return thread;
        });
        try {
            Future<String> future = executor.submit(() -> extract(payload, limit));
            return future.get(EXTRACT_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } finally {
            executor.shutdownNow();
        }
    }

    private String extract(Path payload, long limit) throws Exception {
        byte[] head;
        try (InputStream in = Files.newInputStream(payload)) {
            head = in.readNBytes((int) Math.min(limit, Integer.MAX_VALUE));
        }
        Metadata metadata = new Metadata();
        metadata.set(TikaCoreProperties.RESOURCE_NAME_KEY,
                payload.getFileName() == null ? "payload" : payload.getFileName().toString());
        // parseToString 的 maxStringLength 同时限制抽取字符数，超出后停止读取，避免超大文档撑爆内存
        return tika.parseToString(new ByteArrayInputStream(head), metadata, MAX_TEXT_CHARS);
    }

    private long limitBytes() {
        int configured = configService.getInt(ConfigService.DLP_EXTRACT_LIMIT_BYTES);
        return configured > 0 ? configured : 5L * 1024 * 1024;
    }

    private static String brief(Exception ex) {
        String message = ex.getMessage();
        return message == null || message.isBlank() ? ex.getClass().getSimpleName() : truncate(message, 200);
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, Math.max(0, max - 1)) + "…";
    }
}