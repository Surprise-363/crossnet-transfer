package com.crossnet.transfer.repository;

import com.crossnet.transfer.entity.FlowDefinition;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface FlowDefinitionRepository extends JpaRepository<FlowDefinition, Long> {

    Optional<FlowDefinition> findByCode(String code);

    boolean existsByCode(String code);

    List<FlowDefinition> findAllByOrderByIdAsc();

    List<FlowDefinition> findByEnabledTrueOrderByIdAsc();
}