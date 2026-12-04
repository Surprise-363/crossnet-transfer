package com.crossnet.transfer.service;

import com.crossnet.transfer.common.ApiException;
import com.crossnet.transfer.dto.CreateRoleRequest;
import com.crossnet.transfer.dto.PermissionDto;
import com.crossnet.transfer.dto.RoleDto;
import com.crossnet.transfer.dto.UpdateRoleRequest;
import com.crossnet.transfer.entity.SysPermission;
import com.crossnet.transfer.entity.SysRole;
import com.crossnet.transfer.repository.SysPermissionRepository;
import com.crossnet.transfer.repository.SysRoleRepository;
import com.crossnet.transfer.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Service
public class RoleService {

    private final SysRoleRepository roleRepository;
    private final SysPermissionRepository permissionRepository;
    private final UserRepository userRepository;
    private final AuditService auditService;

    public RoleService(SysRoleRepository roleRepository,
                       SysPermissionRepository permissionRepository,
                       UserRepository userRepository,
                       AuditService auditService) {
        this.roleRepository = roleRepository;
        this.permissionRepository = permissionRepository;
        this.userRepository = userRepository;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public List<RoleDto> list() {
        return roleRepository.findAllByOrderByIdAsc().stream().map(RoleDto::from).toList();
    }

    @Transactional(readOnly = true)
    public List<PermissionDto> permissions() {
        return permissionRepository.findAllByOrderByGroupNameAscCodeAsc().stream()
                .map(PermissionDto::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public SysRole requireEnabledByCode(String code) {
        SysRole role = roleRepository.findByCode(code)
                .orElseThrow(() -> ApiException.badRequest("角色不存在：" + code));
        if (!role.isEnabled()) {
            throw ApiException.badRequest("角色已停用：" + code);
        }
        return role;
    }

    @Transactional
    public RoleDto create(CreateRoleRequest request) {
        String code = request.code().trim();
        if (roleRepository.existsByCode(code)) {
            throw ApiException.conflict("角色编码已存在：" + code);
        }
        SysRole role = new SysRole();
        role.setCode(code);
        role.setName(request.name().trim());
        role.setDescription(request.description());
        role.setBuiltin(false);
        role.setEnabled(true);
        role.setPermissions(resolvePermissions(request.permissionCodes()));
        roleRepository.save(role);
        auditService.record("创建角色", "ROLE", role.getId(),
                "创建角色 " + code + "，权限：" + RoleDto.from(role).permissions());
        return RoleDto.from(role);
    }

    @Transactional
    public RoleDto update(Long id, UpdateRoleRequest request) {
        SysRole role = require(id);
        role.setName(request.name().trim());
        role.setDescription(request.description());
        if (request.enabled() != null) {
            role.setEnabled(request.enabled());
        }
        if (request.permissionCodes() != null) {
            role.setPermissions(resolvePermissions(request.permissionCodes()));
        }
        roleRepository.save(role);
        auditService.record("修改角色", "ROLE", role.getId(),
                "更新角色 " + role.getCode() + "，权限：" + RoleDto.from(role).permissions()
                        + "，启用：" + role.isEnabled());
        return RoleDto.from(role);
    }

    @Transactional
    public void delete(Long id) {
        SysRole role = require(id);
        if (role.isBuiltin()) {
            throw ApiException.badRequest("内置角色不允许删除");
        }
        if (userRepository.existsByRoleId(id)) {
            throw ApiException.conflict("角色已分配给用户，无法删除");
        }
        roleRepository.delete(role);
        auditService.record("删除角色", "ROLE", id, "删除角色 " + role.getCode());
    }

    private SysRole require(Long id) {
        return roleRepository.findById(id)
                .orElseThrow(() -> ApiException.notFound("角色不存在"));
    }

    private Set<SysPermission> resolvePermissions(List<String> codes) {
        Set<SysPermission> permissions = new LinkedHashSet<>();
        if (codes == null) {
            return permissions;
        }
        for (String code : codes) {
            permissions.add(permissionRepository.findByCode(code)
                    .orElseThrow(() -> ApiException.badRequest("权限点不存在：" + code)));
        }
        return permissions;
    }
}