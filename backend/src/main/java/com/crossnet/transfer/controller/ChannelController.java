package com.crossnet.transfer.controller;

import com.crossnet.transfer.common.ApiResponse;
import com.crossnet.transfer.dto.ChannelsDto;
import com.crossnet.transfer.security.ClientIpResolver;
import com.crossnet.transfer.service.ZoneService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 传输通道：按当前登录 IP 解析出的源区域，列出可发起的有序区域对（src → dst）。
 * 已登录即可访问；IP 不在任何区域时 zones/channels 均为空。
 */
@RestController
@RequestMapping("/api/channels")
public class ChannelController {

    private final ZoneService zoneService;
    private final ClientIpResolver clientIpResolver;

    public ChannelController(ZoneService zoneService, ClientIpResolver clientIpResolver) {
        this.zoneService = zoneService;
        this.clientIpResolver = clientIpResolver;
    }

    @GetMapping
    public ApiResponse<ChannelsDto> channels() {
        return ApiResponse.ok(zoneService.channels(clientIpResolver.resolveCurrent()));
    }
}