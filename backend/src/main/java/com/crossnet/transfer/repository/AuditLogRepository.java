package com.crossnet.transfer.repository;

import com.crossnet.transfer.entity.AuditLog;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AuditLogRepository extends JpaRepository<AuditLog, Long> {

    @Query("""
            select a from AuditLog a
            where (:kw = '' or lower(a.username) like lower(concat('%', :kw, '%'))
                   or lower(a.action) like lower(concat('%', :kw, '%'))
                   or lower(a.detail) like lower(concat('%', :kw, '%')))
            """)
    Page<AuditLog> search(@Param("kw") String keyword, Pageable pageable);
}