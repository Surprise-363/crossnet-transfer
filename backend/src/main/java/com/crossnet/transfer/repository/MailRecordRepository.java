package com.crossnet.transfer.repository;

import com.crossnet.transfer.entity.MailRecord;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;

public interface MailRecordRepository extends JpaRepository<MailRecord, Long> {

    @Query("""
            select r from MailRecord r
            where (:status = '' or r.status = :status)
              and (:kw = '' or lower(r.recipients) like lower(concat('%', :kw, '%'))
                   or lower(r.subject) like lower(concat('%', :kw, '%'))
                   or lower(r.templateCode) like lower(concat('%', :kw, '%')))
            """)
    Page<MailRecord> search(@Param("status") String status, @Param("kw") String keyword, Pageable pageable);

    /** 到期且未达重试上限的失败记录，供自动重发调度挑选。 */
    @Query("""
            select r from MailRecord r
            where r.status = 'FAILED'
              and r.retryCount < :maxAttempts
              and r.nextRetryAt is not null
              and r.nextRetryAt <= :now
            order by r.nextRetryAt asc
            """)
    List<MailRecord> findRetryDue(@Param("maxAttempts") int maxAttempts, @Param("now") Instant now);
}