package com.crossnet.transfer.config;

import com.crossnet.transfer.entity.MailTemplate;
import com.crossnet.transfer.repository.MailTemplateRepository;
import com.crossnet.transfer.service.MailService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;

import java.util.Map;

@Component
public class MailTemplateInitializer implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(MailTemplateInitializer.class);

    private final MailTemplateRepository templateRepository;

    public MailTemplateInitializer(MailTemplateRepository templateRepository) {
        this.templateRepository = templateRepository;
    }

    @Override
    public void run(String... args) {
        for (Map.Entry<String, MailService.DefaultTemplate> entry : MailService.defaultTemplates().entrySet()) {
            if (templateRepository.existsByCode(entry.getKey())) {
                continue;
            }
            MailTemplate template = new MailTemplate();
            template.setCode(entry.getKey());
            template.setName(entry.getValue().name());
            template.setSubject(entry.getValue().subject());
            template.setContent(entry.getValue().content());
            template.setEnabled(true);
            templateRepository.save(template);
            log.info("已初始化邮件模板 {}", entry.getKey());
        }
    }
}