package com.crossnet.transfer.service;

import com.crossnet.transfer.common.ApiException;
import com.crossnet.transfer.dto.CreateZoneRequest;
import com.crossnet.transfer.dto.UpdateZoneRequest;
import com.crossnet.transfer.dto.ZoneDto;
import com.crossnet.transfer.entity.SysZone;
import com.crossnet.transfer.repository.SysZoneRepository;
import com.crossnet.transfer.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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

    private SysZone require(Long id) {
        return zoneRepository.findById(id)
                .orElseThrow(() -> ApiException.notFound("区域不存在"));
    }
}