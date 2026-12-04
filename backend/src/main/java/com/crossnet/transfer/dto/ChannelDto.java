package com.crossnet.transfer.dto;

/** 一条可发起的传输通道：有序区域对 src → dst（src != dst）。 */
public record ChannelDto(String srcCode, String srcName, String dstCode, String dstName) {
}