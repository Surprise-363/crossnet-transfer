package com.crossnet.transfer.service;

import com.crossnet.transfer.common.ApiException;
import com.crossnet.transfer.dto.ChannelDto;
import com.crossnet.transfer.dto.ChannelsDto;
import com.crossnet.transfer.dto.CreateZoneRequest;
import com.crossnet.transfer.dto.UpdateZoneRequest;
import com.crossnet.transfer.dto.ZoneDto;
import com.crossnet.transfer.dto.ZoneOptionDto;
import com.crossnet.transfer.entity.SysZone;
import com.crossnet.transfer.repository.SysZoneRepository;
import com.crossnet.transfer.repository.UserRepository;
import com.crossnet.transfer.security.IpUtil;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

@Service
public class ZoneService {

    private final SysZoneRepository zoneRepository;
    private final UserRepository userRepository;
    private final AuditService auditService;

    public ZoneService(SysZoneRepository zoneRepository,
                       UserRepository userRepository,
                       AuditService auditService) {
        this.zoneRepository = zoneRepository;
        this.userRepository = userRepository;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public List<ZoneDto> list() {
        return zoneRepository.findAllByOrderByIdAsc().stream().map(ZoneDto::from).toList();
    }

    @Transactional(readOnly = true)
    public SysZone requireEnabledByCode(String code) {
        SysZone zone = zoneRepository.findByCode(code)
                .orElseThrow(() -> ApiException.badRequest("网络区域不存在：" + code));
        if (!zone.isEnabled()) {
            throw ApiException.badRequest("网络区域已停用：" + code);
        }
        return zone;
    }

    /** 所有启用区域（按 id 升序），用于构造通道目标集合。 */
    @Transactional(readOnly = true)
    public List<SysZone> listEnabledZones() {
        return zoneRepository.findAllByOrderByIdAsc().stream().filter(SysZone::isEnabled).toList();
    }

    /**
     * 解析 IP 归属的区域：enabled 且 ip ∈ ipRanges 且 ip ∉ excludeRanges。
     * 区域允许重叠，故可能返回多个；IP 非法或不在任何区域时返回空列表。
     */
    @Transactional(readOnly = true)
    public List<SysZone> resolveZonesByIp(String ip) {
        if (!IpUtil.isValidIpv4(ip)) {
            return List.of();
        }
        return zoneRepository.findAllByOrderByIdAsc().stream()
                .filter(SysZone::isEnabled)
                .filter(zone -> IpUtil.matchesAny(ip, zone.getIpRanges()))
                .filter(zone -> !IpUtil.matchesAny(ip, zone.getExcludeRanges()))
                .toList();
    }

    /**
     * 当前 IP 可发起的传输通道。
     * zones = resolveZonesByIp(ip)；channels = 每个源区域 → 所有启用且 != 源的目标区域的有序对。
     */
    @Transactional(readOnly = true)
    public ChannelsDto channels(String ip) {
        List<SysZone> sources = resolveZonesByIp(ip);
        List<SysZone> enabled = listEnabledZones();
        List<ZoneOptionDto> zones = sources.stream()
                .map(zone -> new ZoneOptionDto(zone.getCode(), zone.getName())).toList();
        List<ChannelDto> channels = new ArrayList<>();
        for (SysZone src : sources) {
            for (SysZone dst : enabled) {
                if (!dst.getCode().equals(src.getCode())) {
                    channels.add(new ChannelDto(src.getCode(), src.getName(), dst.getCode(), dst.getName()));
                }
            }
        }
        return new ChannelsDto(zones, channels);
    }

    @Transactional
    public ZoneDto create(CreateZoneRequest request) {
        String code = request.code().trim();
        if (zoneRepository.existsByCode(code)) {
            throw ApiException.conflict("区域编码已存在：" + code);
        }
        SysZone zone = new SysZone();
        zone.setCode(code);
        zone.setName(request.name().trim());
        zone.setDescription(request.description());
        zone.setIpRanges(normalizeRanges(request.ipRanges(), "IP 段"));
        zone.setExcludeRanges(normalizeRanges(request.excludeRanges(), "排除 IP 段"));
        zone.setBuiltin(false);
        zone.setEnabled(true);
        zoneRepository.save(zone);
        auditService.record("创建区域", "ZONE", zone.getId(), "创建区域 " + code + " " + zone.getName());
        return ZoneDto.from(zone);
    }

    @Transactional
    public ZoneDto update(Long id, UpdateZoneRequest request) {
        SysZone zone = require(id);
        zone.setName(request.name().trim());
        zone.setDescription(request.description());
        if (request.enabled() != null) {
            zone.setEnabled(request.enabled());
        }
        if (request.ipRanges() != null) {
            zone.setIpRanges(normalizeRanges(request.ipRanges(), "IP 段"));
        }
        if (request.excludeRanges() != null) {
            zone.setExcludeRanges(normalizeRanges(request.excludeRanges(), "排除 IP 段"));
        }
        zoneRepository.save(zone);
        auditService.record("修改区域", "ZONE", zone.getId(),
                "更新区域 " + zone.getCode() + " " + zone.getName() + "，启用：" + zone.isEnabled());
        return ZoneDto.from(zone);
    }

    @Transactional
    public void delete(Long id) {
        SysZone zone = require(id);
        if (zone.isBuiltin()) {
            throw ApiException.badRequest("内置区域不允许删除");
        }
        if (userRepository.existsByZoneId(id)) {
            throw ApiException.conflict("区域已分配给用户，无法删除");
        }
        zoneRepository.delete(zone);
        auditService.record("删除区域", "ZONE", id, "删除区域 " + zone.getCode());
    }

    /** 校验 CIDR 格式并归一化为逗号分隔；空白返回 null。 */
    private String normalizeRanges(String text, String label) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            IpUtil.validateRanges(text);
        } catch (IllegalArgumentException ex) {
            throw ApiException.badRequest(label + "格式不正确：" + ex.getMessage());
        }
        return String.join(",", IpUtil.splitRanges(text));
    }

    private SysZone require(Long id) {
        return zoneRepository.findById(id)
                .orElseThrow(() -> ApiException.notFound("区域不存在"));
    }
}