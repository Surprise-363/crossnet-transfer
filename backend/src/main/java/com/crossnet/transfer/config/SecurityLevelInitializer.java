package com.crossnet.transfer.config;

import com.crossnet.transfer.entity.SecurityLevel;
import com.crossnet.transfer.repository.SecurityLevelRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 幂等种子内置密级 A/B/C/D（公开/内部/秘密/机密），builtin=true 且启用。
 * 默认审批流留空表示使用系统默认流程（app.approval.default-flow）。
 * 必须先于 DataSeeder 执行，保证默认密级 B 在创建任务前存在。
 */
@Component
@Order(15)
public class SecurityLevelInitializer implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(SecurityLevelInitializer.class);

    private final SecurityLevelRepository levelRepository;

    public SecurityLevelInitializer(SecurityLevelRepository levelRepository) {
        this.levelRepository = levelRepository;
    }

    @Override
    @Transactional
    public void run(String... args) {
        seed("A", "公开", 10, "可对外公开的资料，留存 30 天", 30);
        seed("B", "内部", 20, "仅限企业内部流转，留存 90 天", 90);
        seed("C", "秘密", 30, "企业秘密级资料，留存 180 天", 180);
        seed("D", "机密", 40, "企业机密级资料，留存 365 天", 365);
    }

    private void seed(String code, String name, int sortOrder, String description, int retentionDays) {
        if (levelRepository.existsByCode(code)) {
            return;
        }
        SecurityLevel level = new SecurityLevel();
        level.setCode(code);
        level.setName(name);
        level.setSortOrder(sortOrder);
        level.setDescription(description);
        level.setRetentionDays(retentionDays);
        level.setSecureDelete(false);
        level.setDefaultFlowCode(null);
        level.setEnabled(true);
        level.setBuiltin(true);
        levelRepository.save(level);
        log.info("已初始化内置密级 {}（{}，留存 {} 天）", code, name, retentionDays);
    }
}