package com.crossnet.transfer.repository;

import com.crossnet.transfer.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Long> {

    Optional<User> findByUsername(String username);

    boolean existsByUsername(String username);

    List<User> findAllByOrderByIdAsc();

    List<User> findByEnabledTrueOrderByDisplayNameAsc();

    /** 查询启用用户中，其角色包含指定权限点的用户（如 task:approve）。 */
    List<User> findByRolePermissionsCodeAndEnabledTrue(String permissionCode);

    boolean existsByRoleId(Long roleId);

    boolean existsByZoneId(Long zoneId);
}