package com.crossnet.transfer;

import com.crossnet.transfer.config.RbacInitializer;
import com.crossnet.transfer.entity.User;
import com.crossnet.transfer.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

import javax.sql.DataSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 旧库兼容：sys_user 仍带枚举时代的 role/zone 字符串列时，
 * 启动 Initializer 应按 username 映射补齐关联并移除旧列。
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class LegacyUserMigrationTest {

    @Autowired
    private DataSource dataSource;

    @Autowired
    private RbacInitializer rbacInitializer;

    @Autowired
    private UserRepository userRepository;

    @Test
    void migratesLegacyEnumColumnsToRoleAndZoneAssociations() {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        // 模拟旧库：枚举字符串列 + 空关联
        jdbc.execute("ALTER TABLE sys_user ADD COLUMN role VARCHAR(20)");
        jdbc.execute("ALTER TABLE sys_user ADD COLUMN zone VARCHAR(20)");
        jdbc.update("UPDATE sys_user SET role = 'ADMIN', zone = 'INNER' WHERE username = 'admin'");
        jdbc.update("UPDATE sys_user SET role = 'APPROVER', zone = 'INNER' WHERE username = 'approver'");
        jdbc.update("UPDATE sys_user SET role = 'USER', zone = 'INNER' WHERE username = 'alice'");
        jdbc.update("UPDATE sys_user SET role = 'USER', zone = 'OUTER' WHERE username IN ('bob', 'carol')");
        jdbc.update("UPDATE sys_user SET role_id = NULL, zone_id = NULL");

        rbacInitializer.run();

        User admin = userRepository.findByUsername("admin").orElseThrow();
        assertEquals("ADMIN", admin.getRole().getCode());
        assertEquals("INNER", admin.getZone().getCode());
        assertTrue(admin.getRole().getPermissions().stream()
                .anyMatch(permission -> "admin:access".equals(permission.getCode())));

        User approver = userRepository.findByUsername("approver").orElseThrow();
        assertEquals("APPROVER", approver.getRole().getCode());
        assertTrue(approver.getRole().getPermissions().stream()
                .anyMatch(permission -> "task:approve".equals(permission.getCode())));

        User alice = userRepository.findByUsername("alice").orElseThrow();
        assertEquals("USER", alice.getRole().getCode());
        assertEquals("INNER", alice.getZone().getCode());

        User bob = userRepository.findByUsername("bob").orElseThrow();
        assertEquals("USER", bob.getRole().getCode());
        assertEquals("OUTER", bob.getZone().getCode());

        User carol = userRepository.findByUsername("carol").orElseThrow();
        assertEquals("OUTER", carol.getZone().getCode());

        // 旧列已移除，不再阻碍新用户写入
        assertThrows(DataAccessException.class, () -> jdbc.queryForList("SELECT role FROM sys_user"));
        assertThrows(DataAccessException.class, () -> jdbc.queryForList("SELECT zone FROM sys_user"));
    }
}