package com.crossnet.transfer.repository;

import com.crossnet.transfer.entity.SysPermission;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface SysPermissionRepository extends JpaRepository<SysPermission, Long> {

    Optional<SysPermission> findByCode(String code);

    boolean existsByCode(String code);

    List<SysPermission> findAllByOrderByGroupNameAscCodeAsc();
}