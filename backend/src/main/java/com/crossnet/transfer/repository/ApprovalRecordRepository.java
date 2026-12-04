package com.crossnet.transfer.repository;

import com.crossnet.transfer.entity.ApprovalRecord;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ApprovalRecordRepository extends JpaRepository<ApprovalRecord, Long> {

    List<ApprovalRecord> findByTaskIdOrderByCreatedAtAsc(Long taskId);
}