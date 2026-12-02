package com.observability.repository;

import com.observability.dto.AlertRuleSystemStateView;
import com.observability.model.AlertRuleSystemState;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface AlertRuleSystemStateRepository extends JpaRepository<AlertRuleSystemState, Long> {

    Optional<AlertRuleSystemState> findByRuleIdAndSystemKey(Long ruleId, String systemKey);

    @Query("""
            SELECT new com.observability.dto.AlertRuleSystemStateView(
                s.ruleId, s.systemKey, s.currentValue, s.dataSourceStatus, s.lastEvaluatedAt, e.status)
            FROM AlertRuleSystemState s
            LEFT JOIN AlertEvent e ON e.fingerprint = s.activeFingerprint
                AND e.ruleId = s.ruleId AND e.systemKey = s.systemKey
            WHERE s.ruleId IN :ruleIds AND s.systemKey IN :systemKeys
            ORDER BY s.ruleId, s.systemKey
            """)
    List<AlertRuleSystemStateView> findAssignedViews(@Param("ruleIds") List<Long> ruleIds,
                                                    @Param("systemKeys") List<String> systemKeys);
}
