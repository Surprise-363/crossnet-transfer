package com.crossnet.transfer.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * DLP 敏感信息规则：对上传明文抽取文本后逐条正则匹配。
 * 只保存规则与命中次数，任何环节都不落库、不写日志、不出参匹配到的原文。
 */
@Entity
@Table(name = "dlp_rule")
public class DlpRule {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 规则名（唯一），命中摘要与审计中使用，避免暴露正则细节给普通用户。 */
    @Column(nullable = false, unique = true, length = 120)
    private String name;

    /** Java 正则表达式；创建/修改时必须可编译。 */
    @Column(nullable = false, length = 500)
    private String pattern;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private DlpSeverity severity = DlpSeverity.LOW;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private DlpAction action = DlpAction.WARN;

    @Column(nullable = false)
    private boolean enabled = true;

    @Column(length = 500)
    private String description;

    @Column(nullable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;

    @PrePersist
    public void onCreate() {
        Instant now = Instant.now();
        if (createdAt == null) {
            createdAt = now;
        }
        updatedAt = now;
    }

    @PreUpdate
    public void onUpdate() {
        updatedAt = Instant.now();
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getPattern() {
        return pattern;
    }

    public void setPattern(String pattern) {
        this.pattern = pattern;
    }

    public DlpSeverity getSeverity() {
        return severity;
    }

    public void setSeverity(DlpSeverity severity) {
        this.severity = severity;
    }

    public DlpAction getAction() {
        return action;
    }

    public void setAction(DlpAction action) {
        this.action = action;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}