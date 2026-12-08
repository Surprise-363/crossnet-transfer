package com.crossnet.transfer.repository;

import com.crossnet.transfer.entity.DlpRule;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface DlpRuleRepository extends JpaRepository<DlpRule, Long> {

    List<DlpRule> findByEnabledTrueOrderByIdAsc();

    List<DlpRule> findAllByOrderByIdAsc();

    Optional<DlpRule> findByName(String name);

    boolean existsByName(String name);

    boolean existsByNameAndIdNot(String name, Long id);
}