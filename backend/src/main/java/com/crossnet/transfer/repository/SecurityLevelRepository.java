package com.crossnet.transfer.repository;

import com.crossnet.transfer.entity.SecurityLevel;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface SecurityLevelRepository extends JpaRepository<SecurityLevel, Long> {

    Optional<SecurityLevel> findByCode(String code);

    boolean existsByCode(String code);

    List<SecurityLevel> findAllByOrderBySortOrderAscIdAsc();

    List<SecurityLevel> findByEnabledTrueOrderBySortOrderAscIdAsc();
}