package com.crossnet.transfer.service;

import com.crossnet.transfer.entity.ScanStatus;

import java.nio.file.Path;

/**
 * 病毒扫描器抽象：对合片后的明文 payload 扫描（加密/摆渡前）。
 * 默认实现为 clamd TCP INSTREAM；测试可用 @TestConfiguration @Primary 提供替身。
 */
public interface VirusScanner {

    /**
     * @param payload 待扫描文件（明文）
     * @return CLEAN/INFECTED/ERROR/SKIPPED 与不可含文件内容的摘要
     */
    ScanResult scan(Path payload);

    record ScanResult(ScanStatus status, String detail) {

        public static ScanResult clean(String detail) {
            return new ScanResult(ScanStatus.CLEAN, detail);
        }

        public static ScanResult infected(String detail) {
            return new ScanResult(ScanStatus.INFECTED, detail);
        }

        public static ScanResult error(String detail) {
            return new ScanResult(ScanStatus.ERROR, detail);
        }

        public static ScanResult skipped(String detail) {
            return new ScanResult(ScanStatus.SKIPPED, detail);
        }

        public boolean infected() {
            return status == ScanStatus.INFECTED;
        }
    }
}