package com.crossnet.transfer.entity;

/**
 * 安全扫描结论（病毒扫描与 DLP 共用）：
 * CLEAN = 通过；INFECTED = 病毒命中；HIT = DLP 命中敏感规则；
 * ERROR = 扫描执行失败（默认不阻断）；SKIPPED = 未启用或不可扫描。
 * 只保存结论与摘要，绝不保存命中原文。
 */
public enum ScanStatus {
    CLEAN,
    INFECTED,
    HIT,
    ERROR,
    SKIPPED
}