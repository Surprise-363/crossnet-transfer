package com.crossnet.transfer.dto;

import com.crossnet.transfer.entity.MailTemplate;

import java.time.Instant;

public record MailTemplateDto(
        Long id,
        String code,
        String name,
        String subject,
        String content,
        boolean enabled,
        Instant updatedAt) {

    public static MailTemplateDto from(MailTemplate template) {
        return new MailTemplateDto(template.getId(), template.getCode(), template.getName(),
                template.getSubject(), template.getContent(), template.isEnabled(), template.getUpdatedAt());
    }
}