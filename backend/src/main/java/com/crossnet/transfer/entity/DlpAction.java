package com.crossnet.transfer.entity;

/** DLP 规则命中后的处置：WARN 告警放行（默认），BLOCK 清理文件并拒绝上传完成。 */
public enum DlpAction {
    WARN,
    BLOCK
}