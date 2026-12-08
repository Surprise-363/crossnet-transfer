package com.crossnet.transfer.config;

import com.crossnet.transfer.entity.DlpAction;
import com.crossnet.transfer.entity.DlpRule;
import com.crossnet.transfer.entity.DlpSeverity;
import com.crossnet.transfer.repository.DlpRuleRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 幂等种子 DLP 规则（身份证/银行卡/手机号），默认全部 WARN，避免误伤正常业务。
 * 按规则名去重：已存在则跳过，管理端修改/删除后不会在重启时被强制覆盖为初始值（删除后重启会重新种入）。
 */
@Component
@Order(18)
public class DlpRuleInitializer implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(DlpRuleInitializer.class);

    private final DlpRuleRepository ruleRepository;

    public DlpRuleInitializer(DlpRuleRepository ruleRepository) {
        this.ruleRepository = ruleRepository;
    }

    @Override
    @Transactional
    public void run(String... args) {
        seed("身份证号", "\\b\\d{17}[\\dXx]\\b", DlpSeverity.HIGH, DlpAction.WARN,
                "18 位居民身份证号（末位可为 X）；默认告警，可按密级改为阻断");
        seed("银行卡号", "\\b\\d{16,19}\\b", DlpSeverity.MEDIUM, DlpAction.WARN,
                "16-19 位连续数字，可能同时命中身份证号规则");
        seed("手机号", "\\b1[3-9]\\d{9}\\b", DlpSeverity.LOW, DlpAction.WARN,
                "中国大陆 11 位手机号");
    }

    private void seed(String name, String pattern, DlpSeverity severity, DlpAction action, String description) {
        if (ruleRepository.existsByName(name)) {
            return;
        }
        DlpRule rule = new DlpRule();
        rule.setName(name);
        rule.setPattern(pattern);
        rule.setSeverity(severity);
        rule.setAction(action);
        rule.setEnabled(true);
        rule.setDescription(description);
        ruleRepository.save(rule);
        log.info("已初始化 DLP 规则 {}（{}/{}）", name, severity, action);
    }
}