package com.crossnet.transfer.dto;

import java.util.List;

/**
 * GET /api/channels 响应。
 * zones：当前登录 IP 解析出的源区域（可能多个，重叠时）；为空表示 IP 不在任何区域，不能发起传输。
 * channels：以 zones 中每个区域为源、所有启用且不同于源的区域为目标的有序对。
 */
public record ChannelsDto(List<ZoneOptionDto> zones, List<ChannelDto> channels) {
}