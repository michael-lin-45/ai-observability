package com.observability.repository;

import com.observability.model.AlertRuleSystemState;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface AlertRuleSystemStateRepository extends JpaRepository<AlertRuleSystemState, Long> {

    Optional<AlertRuleSystemState> findByRuleIdAndSystemKey(Long ruleId, String systemKey);
}
