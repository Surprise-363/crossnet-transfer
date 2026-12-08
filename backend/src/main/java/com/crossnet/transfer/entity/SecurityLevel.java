package com.crossnet.transfer.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * 数据密级：决定留存天数、是否要求安全擦除（B1b 加密后启用）以及默认审批流。
 * 任务与批次只保存 code 快照，不建外键——密级改配置不影响历史任务。
 */
@Entity
@Table(name = "security_level")
public class SecurityLevel {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 50)
    private String code;

    @Column(nullable = false, length = 50)
    private String name;

    @Column(nullable = false)
    private int sortOrder = 0;

    @Column(length = 200)
    private String description;

    /** 留存天数；0 表示永久留存（不自动清理）。 */
    @Column(nullable = false)
    private int retentionDays = 0;

    /** 是否要求安全擦除；B1a 仅记录标志，物理清理统一为普通删除。 */
    @Column(nullable = false)
    private boolean secureDelete = false;

    /** 该密级默认使用的审批流编码；为空则回退系统默认流程。 */
    @Column(length = 50)
    private String defaultFlowCode;

    @Column(nullable = false)
    private boolean enabled = true;

    /** 内置密级不允许删除。 */
    @Column(nullable = false)
    private boolean builtin = false;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public int getSortOrder() {
        return sortOrder;
    }

    public void setSortOrder(int sortOrder) {
        this.sortOrder = sortOrder;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public int getRetentionDays() {
        return retentionDays;
    }

    public void setRetentionDays(int retentionDays) {
        this.retentionDays = retentionDays;
    }

    public boolean isSecureDelete() {
        return secureDelete;
    }

    public void setSecureDelete(boolean secureDelete) {
        this.secureDelete = secureDelete;
    }

    public String getDefaultFlowCode() {
        return defaultFlowCode;
    }

    public void setDefaultFlowCode(String defaultFlowCode) {
        this.defaultFlowCode = defaultFlowCode;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isBuiltin() {
        return builtin;
    }

    public void setBuiltin(boolean builtin) {
        this.builtin = builtin;
    }
}