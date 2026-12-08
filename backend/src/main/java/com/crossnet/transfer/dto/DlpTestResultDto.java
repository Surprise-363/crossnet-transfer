package com.crossnet.transfer.dto;

/** 仅返回是否匹配与匹配次数，绝不返回匹配到的原文（防泄露）。 */
public record DlpTestResultDto(boolean matched, int matchCount) {
}