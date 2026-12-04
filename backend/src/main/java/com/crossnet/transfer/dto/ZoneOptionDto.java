package com.crossnet.transfer.dto;

/** 区域精简视图（code + name），用于通道与当前 IP 归属区域展示。 */
public record ZoneOptionDto(String code, String name) {
}