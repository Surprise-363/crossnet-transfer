package com.crossnet.transfer.service;

import com.crossnet.transfer.common.ApiException;
import com.crossnet.transfer.dto.CreateUserRequest;
import com.crossnet.transfer.dto.UpdateUserRequest;
import com.crossnet.transfer.dto.UserDto;
import com.crossnet.transfer.dto.UserOptionDto;
import com.crossnet.transfer.entity.User;
import com.crossnet.transfer.repository.UserRepository;
import com.crossnet.transfer.security.PermissionCodes;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class UserService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuditService auditService;
    private final RoleService roleService;
    private final ZoneService zoneService;

    public UserService(UserRepository userRepository,
                       PasswordEncoder passwordEncoder,
                       AuditService auditService,
                       RoleService roleService,
                       ZoneService zoneService) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.auditService = auditService;
        this.roleService = roleService;
        this.zoneService = zoneService;
    }

    @Transactional(readOnly = true)
    public User require(Long id) {
        return userRepository.findById(id)
                .orElseThrow(() -> ApiException.notFound("用户不存在"));
    }

    @Transactional(readOnly = true)
    public List<UserDto> listAll() {
        return userRepository.findAllByOrderByIdAsc().stream().map(UserDto::from).toList();
    }

    @Transactional(readOnly = true)
    public List<UserOptionDto> options(Long excludeUserId) {
        return options(excludeUserId, null);
    }

    /** 可选接收人；zoneCode 非空时仅返回该区域用户（用于按通道目标区域过滤接收人）。 */
    @Transactional(readOnly = true)
    public List<UserOptionDto> options(Long excludeUserId, String zoneCode) {
        boolean filterZone = zoneCode != null && !zoneCode.isBlank();
        String zone = filterZone ? zoneCode.trim() : null;
        return userRepository.findByEnabledTrueOrderByDisplayNameAsc().stream()
                .filter(user -> !user.getId().equals(excludeUserId))
                .filter(user -> !filterZone
                        || (user.getZone() != null && zone.equals(user.getZone().getCode())))
                .map(UserOptionDto::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<UserOptionDto> approvers(Long excludeUserId) {
        return userRepository.findByRolePermissionsCodeAndEnabledTrue(PermissionCodes.TASK_APPROVE).stream()
                .filter(user -> !user.getId().equals(excludeUserId))
                .map(UserOptionDto::from)
                .toList();
    }

    @Transactional
    public UserDto create(CreateUserRequest request) {
        if (userRepository.existsByUsername(request.username())) {
            throw ApiException.conflict("用户名已存在");
        }
        User user = new User();
        user.setUsername(request.username().trim());
        user.setPassword(passwordEncoder.encode(request.password()));
        user.setDisplayName(request.displayName().trim());
        user.setEmail(normalizeEmail(request.email()));
        user.setRole(roleService.requireEnabledByCode(request.roleCode().trim()));
        user.setZone(zoneService.requireEnabledByCode(request.zoneCode().trim()));
        user.setEnabled(request.enabled() == null || request.enabled());
        userRepository.save(user);
        auditService.record("创建用户", "USER", user.getId(), "创建账号 " + user.getUsername());
        return UserDto.from(user);
    }

    @Transactional
    public UserDto update(Long id, UpdateUserRequest request) {
        User user = require(id);
        user.setDisplayName(request.displayName().trim());
        user.setEmail(normalizeEmail(request.email()));
        user.setRole(roleService.requireEnabledByCode(request.roleCode().trim()));
        user.setZone(zoneService.requireEnabledByCode(request.zoneCode().trim()));
        if (request.enabled() != null) {
            user.setEnabled(request.enabled());
        }
        if (request.password() != null && !request.password().isBlank()) {
            user.setPassword(passwordEncoder.encode(request.password()));
        }
        userRepository.save(user);
        auditService.record("修改用户", "USER", user.getId(), "更新账号 " + user.getUsername());
        return UserDto.from(user);
    }

    private String normalizeEmail(String email) {
        if (email == null || email.isBlank()) {
            return null;
        }
        return email.trim();
    }
}