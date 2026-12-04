package com.crossnet.transfer.repository;

import com.crossnet.transfer.entity.TaskFlowInstance;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface TaskFlowInstanceRepository extends JpaRepository<TaskFlowInstance, Long> {

    /** 取任务最近一次提交的流程实例（驳回后重新提交会生成新实例）。 */
    Optional<TaskFlowInstance> findFirstByTaskIdOrderByIdDesc(Long taskId);

    boolean existsByFlowId(Long flowId);
}