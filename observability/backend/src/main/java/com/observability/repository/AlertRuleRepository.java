package com.observability.repository;

import com.observability.model.AlertRule;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/**
 * AlertRule Repository — 告警规则 CRUD
 */
@Repository
public interface AlertRuleRepository extends JpaRepository<AlertRule, Long> {

    /**
     * 查询所有启用的规则
     */
    List<AlertRule> findByEnabledTrue();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM AlertRule r WHERE r.id = :id AND r.enabled = true")
    Optional<AlertRule> findEnabledForEvaluation(@Param("id") Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM AlertRule r WHERE r.id = :id")
    Optional<AlertRule> findForConfigurationUpdate(@Param("id") Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM AlertRule r ORDER BY r.id")
    List<AlertRule> findAllForCatalogSync();

    /**
     * 按严重级别查询
     */
    List<AlertRule> findBySeverity(String severity);

    /**
     * 按指标名查询
     */
    List<AlertRule> findByMetricName(String metricName);

    boolean existsByMetricIdAndEnabledTrue(String metricId);

    List<AlertRule> findByCatalogMetricId(String catalogMetricId);
}
