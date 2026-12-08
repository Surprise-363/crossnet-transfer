package com.crossnet.transfer.service;

import com.crossnet.transfer.entity.ScanStatus;
import org.springframework.stereotype.Service;

import java.util.Locale;

/**
 * 扫描处置决策：只对“命中”阻断，ERROR/SKIPPED 一律不阻断（避免引擎故障导致业务不可用）。
 * 病毒：app.scan.action=WARN（默认）|BLOCK，仅对 INFECTED 生效；
 * DLP：命中规则自身 action=BLOCK 才阻断，WARN 命中只记录。
 */
@Service
public class ScanPolicy {

    private static final String ACTION_BLOCK = "BLOCK";
    private static final String ACTION_WARN = "WARN";

    private final ConfigService configService;

    public ScanPolicy(ConfigService configService) {
        this.configService = configService;
    }

    public String virusAction() {
        String value = configService.get(ConfigService.SCAN_ACTION);
        if (value == null || value.isBlank()) {
            return ACTION_WARN;
        }
        String normalized = value.trim().toUpperCase(Locale.ROOT);
        return ACTION_BLOCK.equals(normalized) ? ACTION_BLOCK : ACTION_WARN;
    }

    public boolean virusBlocking(VirusScanner.ScanResult result) {
        return result != null && result.status() == ScanStatus.INFECTED
                && ACTION_BLOCK.equals(virusAction());
    }

    public boolean dlpBlocking(DlpScanResult result) {
        return result != null && result.status() == ScanStatus.HIT && result.hasBlockingHit();
    }
}