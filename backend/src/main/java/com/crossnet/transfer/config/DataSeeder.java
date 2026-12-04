package com.crossnet.transfer.config;

import com.crossnet.transfer.entity.SysRole;
import com.crossnet.transfer.entity.SysZone;
import com.crossnet.transfer.entity.User;
import com.crossnet.transfer.repository.SysRoleRepository;
import com.crossnet.transfer.repository.SysZoneRepository;
import com.crossnet.transfer.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

@Component
@Order(20)
public class DataSeeder implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(DataSeeder.class);

    private final UserRepository userRepository;
    private final SysRoleRepository roleRepository;
    private final SysZoneRepository zoneRepository;
    private final PasswordEncoder passwordEncoder;

    public DataSeeder(UserRepository userRepository,
                      SysRoleRepository roleRepository,
                      SysZoneRepository zoneRepository,
                      PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.roleRepository = roleRepository;
        this.zoneRepository = zoneRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    public void run(String... args) {
        if (userRepository.count() > 0) {
            return;
        }
        create("admin", "admin123", "系统管理员", "ADMIN", "INNER");
        create("approver", "approver123", "审批员-张工", "APPROVER", "INNER");
        create("alice", "alice123", "内网用户-李雷", "USER", "INNER");
        create("bob", "bob123", "外网用户-韩梅", "USER", "OUTER");
        create("carol", "carol123", "外网用户-王芳", "USER", "OUTER");
        log.info("已初始化演示账号：admin/admin123, approver/approver123, alice/alice123, bob/bob123, carol/carol123");
    }

    private void create(String username, String password, String displayName, String roleCode, String zoneCode) {
        SysRole role = roleRepository.findByCode(roleCode)
                .orElseThrow(() -> new IllegalStateException("内置角色缺失：" + roleCode));
        SysZone zone = zoneRepository.findByCode(zoneCode)
                .orElseThrow(() -> new IllegalStateException("内置区域缺失：" + zoneCode));
        User user = new User();
        user.setUsername(username);
        user.setPassword(passwordEncoder.encode(password));
        user.setDisplayName(displayName);
        user.setRole(role);
        user.setZone(zone);
        user.setEnabled(true);
        userRepository.save(user);
    }
}