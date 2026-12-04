package com.crossnet.transfer.config;

import com.crossnet.transfer.entity.SysPermission;
import com.crossnet.transfer.entity.SysRole;
import com.crossnet.transfer.entity.SysZone;
import com.crossnet.transfer.entity.User;
import com.crossnet.transfer.repository.SysPermissionRepository;
import com.crossnet.transfer.repository.SysRoleRepository;
import com.crossnet.transfer.repository.SysZoneRepository;
import com.crossnet.transfer.repository.UserRepository;
import com.crossnet.transfer.security.PermissionCodes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 初始化权限点、内置角色与内置区域（幂等），并兼容旧库：
 * 若 sys_user 仍保留枚举时代的 role/zone 字符串列，按 username 映射补齐
 * role_id/zone_id 关联后删除旧列；对关联为空的用户同样按映射补齐。
 * 必须先于 DataSeeder 执行。
 */
@Component
@Order(10)
public class RbacInitializer implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(RbacInitializer.class);

    private static final Map<String, String> DEMO_ROLE_BY_USERNAME = Map.of(
            "admin", "ADMIN",
            "approver", "APPROVER",
            "alice", "USER",
            "bob", "USER",
            "carol", "USER");

    private static final Map<String, String> DEMO_ZONE_BY_USERNAME = Map.of(
            "admin", "INNER",
            "approver", "INNER",
            "alice", "INNER",
            "bob", "OUTER",
            "carol", "OUTER");

    private final SysPermissionRepository permissionRepository;
    private final SysRoleRepository roleRepository;
    private final SysZoneRepository zoneRepository;
    private final UserRepository userRepository;
    private final DataSource dataSource;

    public RbacInitializer(SysPermissionRepository permissionRepository,
                           SysRoleRepository roleRepository,
                           SysZoneRepository zoneRepository,
                           UserRepository userRepository,
                           DataSource dataSource) {
        this.permissionRepository = permissionRepository;
        this.roleRepository = roleRepository;
        this.zoneRepository = zoneRepository;
        this.userRepository = userRepository;
        this.dataSource = dataSource;
    }

    @Override
    @Transactional
    public void run(String... args) {
        seedPermissions();
        seedRoles();
        seedZones();
        migrateLegacyUserColumns();
        fillMissingRoleAndZone();
    }

    private void seedPermissions() {
        Map<String, String[]> definitions = new LinkedHashMap<>();
        definitions.put(PermissionCodes.ADMIN_ACCESS, new String[]{"访问管理后台", "系统管理"});
        definitions.put(PermissionCodes.ADMIN_USERS, new String[]{"用户管理", "系统管理"});
        definitions.put(PermissionCodes.ADMIN_ROLES, new String[]{"角色管理", "系统管理"});
        definitions.put(PermissionCodes.ADMIN_ZONES, new String[]{"网络区域管理", "系统管理"});
        definitions.put(PermissionCodes.ADMIN_FLOWS, new String[]{"审批流程配置", "系统管理"});
        definitions.put(PermissionCodes.ADMIN_JOBS, new String[]{"定时任务管理", "系统管理"});
        definitions.put(PermissionCodes.ADMIN_CONFIG, new String[]{"系统参数配置", "系统管理"});
        definitions.put(PermissionCodes.ADMIN_MAIL, new String[]{"邮件模板与记录管理", "系统管理"});
        definitions.put(PermissionCodes.ADMIN_REPORTS, new String[]{"统计报表查看", "系统管理"});
        definitions.put(PermissionCodes.ADMIN_AUDIT, new String[]{"审计日志查看", "系统管理"});
        definitions.put(PermissionCodes.TASK_CREATE, new String[]{"创建传输任务", "传输业务"});
        definitions.put(PermissionCodes.TASK_APPROVE, new String[]{"审批传输任务", "传输业务"});
        for (Map.Entry<String, String[]> entry : definitions.entrySet()) {
            if (permissionRepository.existsByCode(entry.getKey())) {
                continue;
            }
            SysPermission permission = new SysPermission();
            permission.setCode(entry.getKey());
            permission.setName(entry.getValue()[0]);
            permission.setGroupName(entry.getValue()[1]);
            permissionRepository.save(permission);
        }
    }

    private void seedRoles() {
        seedRole("ADMIN", "系统管理员", "拥有全部系统权限", List.of(
                PermissionCodes.ADMIN_ACCESS, PermissionCodes.ADMIN_USERS, PermissionCodes.ADMIN_ROLES,
                PermissionCodes.ADMIN_ZONES, PermissionCodes.ADMIN_FLOWS, PermissionCodes.ADMIN_JOBS,
                PermissionCodes.ADMIN_CONFIG, PermissionCodes.ADMIN_MAIL, PermissionCodes.ADMIN_REPORTS,
                PermissionCodes.ADMIN_AUDIT, PermissionCodes.TASK_CREATE, PermissionCodes.TASK_APPROVE));
        seedRole("APPROVER", "审批员", "可创建并审批传输任务", List.of(
                PermissionCodes.TASK_CREATE, PermissionCodes.TASK_APPROVE));
        seedRole("USER", "普通用户", "可创建传输任务", List.of(PermissionCodes.TASK_CREATE));
    }

    private void seedRole(String code, String name, String description, List<String> permissionCodes) {
        if (roleRepository.existsByCode(code)) {
            return;
        }
        SysRole role = new SysRole();
        role.setCode(code);
        role.setName(name);
        role.setDescription(description);
        role.setBuiltin(true);
        role.setEnabled(true);
        Set<SysPermission> permissions = new LinkedHashSet<>();
        for (String permissionCode : permissionCodes) {
            permissions.add(permissionRepository.findByCode(permissionCode)
                    .orElseThrow(() -> new IllegalStateException("权限点缺失：" + permissionCode)));
        }
        role.setPermissions(permissions);
        roleRepository.save(role);
        log.info("已初始化内置角色 {}", code);
    }

    private void seedZones() {
        seedZone("INNER", "内网", "内部网络区域", "192.168.113.0/24");
        seedZone("OUTER", "外网", "外部网络区域", "192.168.3.0/24");
    }

    private void seedZone(String code, String name, String description, String ipRanges) {
        var existing = zoneRepository.findByCode(code);
        if (existing.isPresent()) {
            SysZone zone = existing.get();
            // 对已存在但 ipRanges 为空的内置区域补齐默认网段（幂等）。
            if (zone.isBuiltin() && (zone.getIpRanges() == null || zone.getIpRanges().isBlank())) {
                zone.setIpRanges(ipRanges);
                zoneRepository.save(zone);
                log.info("已补齐内置区域 {} 的 IP 段 {}", code, ipRanges);
            }
            return;
        }
        SysZone zone = new SysZone();
        zone.setCode(code);
        zone.setName(name);
        zone.setDescription(description);
        zone.setIpRanges(ipRanges);
        zone.setBuiltin(true);
        zone.setEnabled(true);
        zoneRepository.save(zone);
        log.info("已初始化内置区域 {}（IP 段 {}）", code, ipRanges);
    }

    /**
     * 旧库兼容：sys_user 若仍有枚举时代的 role/zone 字符串列（NOT NULL），
     * 先按 username 映射（其次旧列值）补齐 role_id/zone_id，再删除旧列，
     * 避免新建用户时因旧列 NOT NULL 约束失败。
     */
    private void migrateLegacyUserColumns() {
        boolean hasLegacyRole;
        boolean hasLegacyZone;
        try (Connection connection = dataSource.getConnection()) {
            Set<String> columns = new HashSet<>();
            try (ResultSet rs = connection.getMetaData()
                    .getColumns(connection.getCatalog(), null, "sys_user", null)) {
                while (rs.next()) {
                    columns.add(rs.getString("COLUMN_NAME").toLowerCase(Locale.ROOT));
                }
            }
            hasLegacyRole = columns.contains("role");
            hasLegacyZone = columns.contains("zone");
        } catch (SQLException ex) {
            log.warn("读取 sys_user 列信息失败，跳过旧列迁移: {}", ex.getMessage());
            return;
        }
        if (!hasLegacyRole && !hasLegacyZone) {
            return;
        }
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        String select = "SELECT id, username, role_id, zone_id"
                + (hasLegacyRole ? ", role" : "")
                + (hasLegacyZone ? ", zone" : "")
                + " FROM sys_user";
        int migrated = 0;
        for (Map<String, Object> row : jdbc.queryForList(select)) {
            Long id = ((Number) row.get("id")).longValue();
            String username = String.valueOf(row.get("username"));
            if (row.get("role_id") == null) {
                String legacy = hasLegacyRole && row.get("role") != null
                        ? String.valueOf(row.get("role")) : null;
                String code = resolveRoleCode(username, legacy);
                Long roleId = roleRepository.findByCode(code)
                        .orElseThrow(() -> new IllegalStateException("角色缺失：" + code)).getId();
                jdbc.update("UPDATE sys_user SET role_id = ? WHERE id = ?", roleId, id);
                migrated++;
            }
            if (row.get("zone_id") == null) {
                String legacy = hasLegacyZone && row.get("zone") != null
                        ? String.valueOf(row.get("zone")) : null;
                String code = resolveZoneCode(username, legacy);
                Long zoneId = zoneRepository.findByCode(code)
                        .orElseThrow(() -> new IllegalStateException("区域缺失：" + code)).getId();
                jdbc.update("UPDATE sys_user SET zone_id = ? WHERE id = ?", zoneId, id);
                migrated++;
            }
        }
        if (hasLegacyRole) {
            jdbc.execute("ALTER TABLE sys_user DROP COLUMN role");
        }
        if (hasLegacyZone) {
            jdbc.execute("ALTER TABLE sys_user DROP COLUMN zone");
        }
        log.info("sys_user 旧枚举列迁移完成：补齐 {} 处关联，已删除旧 role/zone 列", migrated);
    }

    /** 无旧列但关联为空的用户（如手工建库），按 username 映射补齐。 */
    private void fillMissingRoleAndZone() {
        for (User user : userRepository.findAll()) {
            boolean changed = false;
            if (user.getRole() == null) {
                String code = resolveRoleCode(user.getUsername(), null);
                user.setRole(roleRepository.findByCode(code)
                        .orElseThrow(() -> new IllegalStateException("角色缺失：" + code)));
                changed = true;
            }
            if (user.getZone() == null) {
                String code = resolveZoneCode(user.getUsername(), null);
                user.setZone(zoneRepository.findByCode(code)
                        .orElseThrow(() -> new IllegalStateException("区域缺失：" + code)));
                changed = true;
            }
            if (changed) {
                userRepository.save(user);
                log.info("已补齐用户 {} 的角色/区域关联", user.getUsername());
            }
        }
    }

    private String resolveRoleCode(String username, String legacyValue) {
        String demo = DEMO_ROLE_BY_USERNAME.get(username);
        if (demo != null) {
            return demo;
        }
        if (legacyValue != null && roleRepository.existsByCode(legacyValue)) {
            return legacyValue;
        }
        return "USER";
    }

    private String resolveZoneCode(String username, String legacyValue) {
        String demo = DEMO_ZONE_BY_USERNAME.get(username);
        if (demo != null) {
            return demo;
        }
        if (legacyValue != null && zoneRepository.existsByCode(legacyValue)) {
            return legacyValue;
        }
        return "INNER";
    }
}