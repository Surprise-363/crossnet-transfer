package com.crossnet.transfer.service;

import com.crossnet.transfer.entity.ScanStatus;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 处置决策单测：默认 WARN 放行，显式 BLOCK 才阻断；ERROR/SKIPPED 从不阻断。
 */
class ScanPolicyTest {

    private final ConfigService configService = mock(ConfigService.class);

    private ScanPolicy policy(String action) {
        when(configService.get(ConfigService.SCAN_ACTION)).thenReturn(action);
        return new ScanPolicy(configService);
    }

    private DlpScanResult dlp(String action) {
        return new DlpScanResult(ScanStatus.HIT, "命中 1 条规则：手机号(LOW)×1",
                List.of(new DlpScanResult.DlpMatch("手机号", "LOW", action, 1)));
    }

    @Test
    void virusWarnAllowsInfected() {
        ScanPolicy policy = policy("WARN");
        assertFalse(policy.virusBlocking(VirusScanner.ScanResult.infected("命中病毒签名：Eicar")));
        assertFalse(policy.virusBlocking(VirusScanner.ScanResult.clean("未发现病毒")));
        assertFalse(policy.virusBlocking(VirusScanner.ScanResult.error("引擎不可用")));
        assertFalse(policy.virusBlocking(VirusScanner.ScanResult.skipped("未启用")));
    }

    @Test
    void virusBlockRejectsOnlyInfected() {
        ScanPolicy policy = policy("block");
        assertTrue(policy.virusBlocking(VirusScanner.ScanResult.infected("命中病毒签名：Eicar")));
        assertFalse(policy.virusBlocking(VirusScanner.ScanResult.error("引擎不可用")));
        assertFalse(policy.virusBlocking(VirusScanner.ScanResult.clean("未发现病毒")));
    }

    @Test
    void unknownVirusActionFallsBackToWarn() {
        ScanPolicy policy = policy("MAYBE");
        assertFalse(policy.virusBlocking(VirusScanner.ScanResult.infected("x")));
    }

    @Test
    void dlpBlocksOnlyWhenMatchedRuleIsBlock() {
        ScanPolicy policy = policy("WARN");
        assertTrue(policy.dlpBlocking(dlp("BLOCK")));
        assertFalse(policy.dlpBlocking(dlp("WARN")));
        assertFalse(policy.dlpBlocking(DlpScanResult.of(ScanStatus.CLEAN, "未命中")));
        assertFalse(policy.dlpBlocking(DlpScanResult.of(ScanStatus.SKIPPED, "已禁用")));
    }
}