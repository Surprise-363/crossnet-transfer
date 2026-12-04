package com.crossnet.transfer.security;

import com.crossnet.transfer.entity.SysPermission;
import com.crossnet.transfer.entity.SysRole;
import com.crossnet.transfer.entity.User;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

public class CustomUserDetails implements UserDetails {

    private final Long id;
    private final String username;
    private final String password;
    private final String displayName;
    private final String roleCode;
    private final String zoneCode;
    private final Set<String> permissionCodes;
    private final boolean enabled;

    public CustomUserDetails(User user) {
        this.id = user.getId();
        this.username = user.getUsername();
        this.password = user.getPassword();
        this.displayName = user.getDisplayName();
        SysRole role = user.getRole();
        this.roleCode = role == null ? null : role.getCode();
        this.zoneCode = user.getZone() == null ? null : user.getZone().getCode();
        this.permissionCodes = role == null
                ? Set.of()
                : role.getPermissions().stream()
                        .map(SysPermission::getCode)
                        .collect(Collectors.toUnmodifiableSet());
        this.enabled = user.isEnabled();
    }

    public Long getId() {
        return id;
    }

    public String getDisplayName() {
        return displayName;
    }

    public String getRoleCode() {
        return roleCode;
    }

    public String getZoneCode() {
        return zoneCode;
    }

    public Set<String> getPermissionCodes() {
        return permissionCodes;
    }

    public boolean hasPermission(String permissionCode) {
        return permissionCodes.contains(permissionCode);
    }

    public boolean isApprover() {
        return hasPermission(PermissionCodes.TASK_APPROVE);
    }

    public boolean isAdmin() {
        return hasPermission(PermissionCodes.ADMIN_ACCESS);
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        List<GrantedAuthority> authorities = new ArrayList<>();
        if (roleCode != null) {
            authorities.add(new SimpleGrantedAuthority("ROLE_" + roleCode));
        }
        for (String code : permissionCodes) {
            authorities.add(new SimpleGrantedAuthority(code));
        }
        return authorities;
    }

    @Override
    public String getPassword() {
        return password;
    }

    @Override
    public String getUsername() {
        return username;
    }

    @Override
    public boolean isAccountNonExpired() {
        return true;
    }

    @Override
    public boolean isAccountNonLocked() {
        return true;
    }

    @Override
    public boolean isCredentialsNonExpired() {
        return true;
    }

    @Override
    public boolean isEnabled() {
        return enabled;
    }
}