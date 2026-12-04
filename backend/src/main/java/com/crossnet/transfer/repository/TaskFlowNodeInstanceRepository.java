package com.crossnet.transfer.repository;

import com.crossnet.transfer.entity.TaskFlowNodeInstance;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface TaskFlowNodeInstanceRepository extends JpaRepository<TaskFlowNodeInstance, Long> {

    List<TaskFlowNodeInstance> findByInstanceIdOrderByNodeOrderAsc(Long instanceId);

    Optional<TaskFlowNodeInstance> findByInstanceIdAndNodeOrder(Long instanceId, int nodeOrder);
}