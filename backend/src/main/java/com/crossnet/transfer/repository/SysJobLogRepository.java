package com.crossnet.transfer.repository;

import com.crossnet.transfer.entity.SysJobLog;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SysJobLogRepository extends JpaRepository<SysJobLog, Long> {

    Page<SysJobLog> findByJobCodeOrderByStartedAtDescIdDesc(String jobCode, Pageable pageable);
}