package com.crossnet.transfer.security;

/**
 * 系统权限点常量。权限点由 RbacInitializer 种子化到 sys_permission，
 * 鉴权统一使用 hasAuthority(权限点) 而非硬编码角色。
 */
public final class PermissionCodes {

    public static final String ADMIN_ACCESS = "admin:access";
    public static final String ADMIN_USERS = "admin:users";
    public static final String ADMIN_ROLES = "admin:roles";
    public static final String ADMIN_ZONES = "admin:zones";
    public static final String ADMIN_FLOWS = "admin:flows";
    public static final String ADMIN_JOBS = "admin:jobs";
    public static final String ADMIN_CONFIG = "admin:config";
    public static final String ADMIN_MAIL = "admin:mail";
    public static final String ADMIN_REPORTS = "admin:reports";
    public static final String ADMIN_AUDIT = "admin:audit";
    public static final String TASK_CREATE = "task:create";
    public static final String TASK_APPROVE = "task:approve";

    private PermissionCodes() {
    }
}