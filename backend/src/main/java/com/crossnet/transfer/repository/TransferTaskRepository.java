package com.crossnet.transfer.repository;

import com.crossnet.transfer.entity.TaskStatus;
import com.crossnet.transfer.entity.TransferTask;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

public interface TransferTaskRepository extends JpaRepository<TransferTask, Long> {

    @Query("""
            select t from TransferTask t
            where t.sender.id = :userId
              and (:kw = '' or lower(t.title) like lower(concat('%', :kw, '%')) or t.taskNo like concat('%', :kw, '%'))
            """)
    Page<TransferTask> searchMine(@Param("userId") Long userId, @Param("kw") String keyword, Pageable pageable);

    @Query("""
            select t from TransferTask t
            where t.status = :status
              and (:kw = '' or lower(t.title) like lower(concat('%', :kw, '%')) or t.taskNo like concat('%', :kw, '%'))
            """)
    Page<TransferTask> searchByStatus(@Param("status") TaskStatus status, @Param("kw") String keyword, Pageable pageable);

    @Query("""
            select t from TransferTask t
            where t.receiver.id = :userId
              and t.status in :statuses
              and (:kw = '' or lower(t.title) like lower(concat('%', :kw, '%')) or t.taskNo like concat('%', :kw, '%'))
            """)
    Page<TransferTask> searchInbox(@Param("userId") Long userId,
                                   @Param("statuses") Collection<TaskStatus> statuses,
                                   @Param("kw") String keyword,
                                   Pageable pageable);

    @Query("""
            select t from TransferTask t
            where (:kw = '' or lower(t.title) like lower(concat('%', :kw, '%')) or t.taskNo like concat('%', :kw, '%'))
            """)
    Page<TransferTask> searchAll(@Param("kw") String keyword, Pageable pageable);

    long countBySenderId(Long senderId);

    List<TransferTask> findByBatchIdOrderByIdAsc(Long batchId);

    /**
     * 秒传候选：同发送人/接收人/源区域/目标区域/文件哈希，且已完成摆渡（released 文件存在性由调用方校验）。
     * 仅按精确组合查询，禁止跨用户或跨区域命中，避免被用于内容探测。
     */
    @Query("""
            select t from TransferTask t
            where t.sender.id = :senderId
              and t.receiver.id = :receiverId
              and t.senderZone = :senderZone
              and t.receiverZone = :receiverZone
              and lower(t.fileSha256) = lower(:fileSha256)
              and t.status in :statuses
              and t.releasedPath is not null
            order by t.id desc
            """)
    List<TransferTask> findDedupCandidates(@Param("senderId") Long senderId,
                                           @Param("receiverId") Long receiverId,
                                           @Param("senderZone") String senderZone,
                                           @Param("receiverZone") String receiverZone,
                                           @Param("fileSha256") String fileSha256,
                                           @Param("statuses") Collection<TaskStatus> statuses);

    boolean existsByFlowCode(String flowCode);

    boolean existsBySecurityLevelCode(String securityLevelCode);

    /**
     * 留存清理候选：已摆渡/已接收、有效期已过且尚未按策略清理。
     */
    @Query("""
            select t from TransferTask t
            where t.status in :statuses
              and t.expireAt is not null
              and t.expireAt <= :now
              and t.purgedAt is null
            order by t.id asc
            """)
    List<TransferTask> findRetentionCandidates(@Param("statuses") Collection<TaskStatus> statuses,
                                               @Param("now") Instant now);

    long countByReceiverIdAndStatusIn(Long receiverId, Collection<TaskStatus> statuses);

    long countByStatus(TaskStatus status);

    @Query("select coalesce(sum(t.fileSize), 0) from TransferTask t")
    long sumAllFileSize();

    @Query(value = """
            SELECT CAST(created_at AS DATE) AS stat_date, COUNT(*), COALESCE(SUM(file_size), 0)
            FROM transfer_task
            WHERE created_at >= :fromTime
            GROUP BY CAST(created_at AS DATE)
            ORDER BY CAST(created_at AS DATE)
            """, nativeQuery = true)
    List<Object[]> dailyCreated(@Param("fromTime") Instant fromTime);

    @Query(value = """
            SELECT CAST(transferred_at AS DATE) AS stat_date, COUNT(*), COALESCE(SUM(file_size), 0)
            FROM transfer_task
            WHERE transferred_at IS NOT NULL AND transferred_at >= :fromTime
            GROUP BY CAST(transferred_at AS DATE)
            ORDER BY CAST(transferred_at AS DATE)
            """, nativeQuery = true)
    List<Object[]> dailyTransferred(@Param("fromTime") Instant fromTime);

    @Query(value = """
            SELECT CAST(received_at AS DATE) AS stat_date, COUNT(*), COALESCE(SUM(file_size), 0)
            FROM transfer_task
            WHERE received_at IS NOT NULL AND received_at >= :fromTime
            GROUP BY CAST(received_at AS DATE)
            ORDER BY CAST(received_at AS DATE)
            """, nativeQuery = true)
    List<Object[]> dailyReceived(@Param("fromTime") Instant fromTime);

    @Query(value = """
            SELECT sender_zone, receiver_zone, COUNT(*), COALESCE(SUM(file_size), 0)
            FROM transfer_task
            GROUP BY sender_zone, receiver_zone
            """, nativeQuery = true)
    List<Object[]> directionStats();

    @Query(value = """
            SELECT u.display_name, COUNT(*), COALESCE(SUM(t.file_size), 0)
            FROM transfer_task t JOIN sys_user u ON u.id = t.sender_id
            GROUP BY u.id, u.display_name
            """, nativeQuery = true)
    List<Object[]> senderStats();

    @Query(value = """
            SELECT u.display_name, COUNT(*), COALESCE(SUM(t.file_size), 0)
            FROM transfer_task t JOIN sys_user u ON u.id = t.receiver_id
            GROUP BY u.id, u.display_name
            """, nativeQuery = true)
    List<Object[]> receiverStats();

    @Query("select t.fileName, t.fileSize from TransferTask t where t.createdAt >= :fromTime")
    List<Object[]> fileNamesSince(@Param("fromTime") Instant fromTime);

    @Query("""
            select t from TransferTask t
            where exists (select a.id from ApprovalRecord a where a.task = t and a.approver.id = :userId)
              and (:kw = '' or lower(t.title) like lower(concat('%', :kw, '%')) or t.taskNo like concat('%', :kw, '%'))
            """)
    Page<TransferTask> searchHandled(@Param("userId") Long userId, @Param("kw") String keyword, Pageable pageable);

    @Query("""
            select count(distinct t) from TransferTask t
            where exists (select a.id from ApprovalRecord a where a.task = t and a.approver.id = :userId)
            """)
    long countHandled(@Param("userId") Long userId);

    @Query("""
            select t from TransferTask t
            where t.status = :status
              and (t.assignedApprover is null or t.assignedApprover.id = :userId)
              and (:kw = '' or lower(t.title) like lower(concat('%', :kw, '%')) or t.taskNo like concat('%', :kw, '%'))
            """)
    Page<TransferTask> searchPendingForApprover(@Param("status") TaskStatus status,
                                                @Param("userId") Long userId,
                                                @Param("kw") String keyword,
                                                Pageable pageable);

    @Query("""
            select count(t) from TransferTask t
            where t.status = :status
              and (t.assignedApprover is null or t.assignedApprover.id = :userId)
            """)
    long countPendingForApprover(@Param("status") TaskStatus status, @Param("userId") Long userId);

    @Query("""
            select t from TransferTask t
            where t.status = com.crossnet.transfer.entity.TaskStatus.PENDING_APPROVAL
              and t.approvalDueAt is not null
              and t.approvalDueAt < :now
            """)
    List<TransferTask> findOverduePending(@Param("now") Instant now);
}