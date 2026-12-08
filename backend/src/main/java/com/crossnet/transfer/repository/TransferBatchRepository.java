package com.crossnet.transfer.repository;

import com.crossnet.transfer.entity.TransferBatch;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TransferBatchRepository extends JpaRepository<TransferBatch, Long> {

    @Query("""
            select b from TransferBatch b
            where b.sender.id = :userId
              and (:kw = '' or lower(b.title) like lower(concat('%', :kw, '%'))
                   or b.batchNo like concat('%', :kw, '%'))
            """)
    Page<TransferBatch> searchMine(@Param("userId") Long userId,
                                   @Param("kw") String keyword,
                                   Pageable pageable);

    @Query("""
            select b from TransferBatch b
            where b.receiver.id = :userId
              and (:kw = '' or lower(b.title) like lower(concat('%', :kw, '%'))
                   or b.batchNo like concat('%', :kw, '%'))
            """)
    Page<TransferBatch> searchInbox(@Param("userId") Long userId,
                                    @Param("kw") String keyword,
                                    Pageable pageable);

    boolean existsBySecurityLevelCode(String securityLevelCode);
}