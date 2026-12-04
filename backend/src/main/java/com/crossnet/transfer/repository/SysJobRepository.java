package com.crossnet.transfer.repository;

import com.crossnet.transfer.entity.SysJob;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface SysJobRepository extends JpaRepository<SysJob, Long> {

    Optional<SysJob> findByCode(String code);

    boolean existsByCode(String code);

    List<SysJob> findAllByOrderByIdAsc();
}