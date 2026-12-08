package com.crossnet.transfer.service;

import com.crossnet.transfer.entity.ScanStatus;

import java.util.List;
import java.util.stream.Collectors;

/**
 * DLP 扫描结论。
 *
 * @param status  CLEAN/HIT/ERROR/SKIPPED
 * @param detail  摘要（规则名/次数/跳过原因），最多 2000 字符，绝不包含匹配原文
 * @param matches 命中的规则摘要（不包含匹配内容）
 */
public record DlpScanResult(ScanStatus status, String detail, List<DlpMatch> matches) {

    public DlpScanResult {
        matches = matches == null ? List.of() : List.copyOf(matches);
    }

    public record DlpMatch(String ruleName, String severity, String action, long matchCount) {
    }

    public static DlpScanResult of(ScanStatus status, String detail) {
        return new DlpScanResult(status, detail, List.of());
    }

    public boolean hit() {
        return status == ScanStatus.HIT;
    }

    /** 是否存在 action=BLOCK 的命中规则。 */
    public boolean hasBlockingHit() {
        return matches.stream().anyMatch(match -> "BLOCK".equalsIgnoreCase(match.action()));
    }

    /** 供任务事件/审计使用的紧凑摘要（规则名与次数）。 */
    public String summary() {
        if (matches.isEmpty()) {
            return detail == null ? "" : detail;
        }
        return matches.stream()
                .map(match -> match.ruleName() + "(" + match.severity() + ")×" + match.matchCount())
                .collect(Collectors.joining("，"));
    }
}