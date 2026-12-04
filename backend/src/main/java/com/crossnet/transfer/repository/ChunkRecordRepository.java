package com.crossnet.transfer.repository;

import com.crossnet.transfer.entity.ChunkRecord;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface ChunkRecordRepository extends JpaRepository<ChunkRecord, Long> {

    Optional<ChunkRecord> findByTaskIdAndChunkIndex(Long taskId, int chunkIndex);

    List<ChunkRecord> findByTaskIdOrderByChunkIndexAsc(Long taskId);

    long countByTaskId(Long taskId);

    @Query("select c.chunkIndex from ChunkRecord c where c.task.id = :taskId order by c.chunkIndex asc")
    List<Integer> findChunkIndexes(@Param("taskId") Long taskId);

    @Query("select coalesce(sum(c.size), 0) from ChunkRecord c where c.task.id = :taskId")
    long sumSizeByTaskId(@Param("taskId") Long taskId);

    @Modifying
    @Query("delete from ChunkRecord c where c.task.id = :taskId")
    void deleteByTaskId(@Param("taskId") Long taskId);

    @Modifying
    @Query(value = """
            INSERT IGNORE INTO chunk_record (task_id, chunk_index, size, created_at)
            VALUES (:taskId, :chunkIndex, :size, NOW(6))
            """, nativeQuery = true)
    int insertIgnore(@Param("taskId") Long taskId,
                     @Param("chunkIndex") int chunkIndex,
                     @Param("size") long size);
}