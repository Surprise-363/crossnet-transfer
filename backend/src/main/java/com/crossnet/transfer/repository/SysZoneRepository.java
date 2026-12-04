package com.crossnet.transfer.repository;

import com.crossnet.transfer.entity.SysZone;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface SysZoneRepository extends JpaRepository<SysZone, Long> {

    Optional<SysZone> findByCode(String code);

    boolean existsByCode(String code);

    List<SysZone> findAllByOrderByIdAsc();
}