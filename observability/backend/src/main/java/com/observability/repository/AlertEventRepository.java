package com.observability.repository;

import com.observability.model.AlertEvent;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * AlertEvent Repository — 告警事件查询
 */
@Repository
public interface AlertEventRepository extends JpaRepository<AlertEvent, Long> {

    /**
     * 按系统范围、规则、状态与时间范围分页查询告警事件
     */
    @Query("SELECT e FROM AlertEvent e WHERE " +
           "e.systemKey IN :systemKeys " +
           "AND (:ruleId IS NULL OR e.ruleId = :ruleId) " +
           "AND (:status IS NULL OR :status = '' OR e.status = :status) " +
           "AND (:from IS NULL OR e.triggeredAt >= :from) " +
           "AND (:to IS NULL OR e.triggeredAt <= :to) " +
           "ORDER BY e.triggeredAt DESC")
    Page<AlertEvent> findScopedEvents(@Param("systemKeys") Collection<String> systemKeys,
                                      @Param("ruleId") Long ruleId,
                                      @Param("status") String status,
                                      @Param("from") Instant from,
                                      @Param("to") Instant to,
                                      Pageable pageable);

    /**
     * 按时间范围查询告警事件
     */
    @Query("SELECT e FROM AlertEvent e WHERE " +
           "(e.triggeredAt >= :from OR :from IS NULL) " +
           "AND (e.triggeredAt <= :to OR :to IS NULL) " +
           "ORDER BY e.triggeredAt DESC")
    Page<AlertEvent> findByTimeRange(@Param("from") Instant from,
                                       @Param("to") Instant to,
                                       Pageable pageable);

    /**
     * 按规则 ID 和时间范围查询
     */
    @Query("SELECT e FROM AlertEvent e WHERE " +
           "e.ruleId = :ruleId " +
           "AND (e.triggeredAt >= :from OR :from IS NULL) " +
           "AND (e.triggeredAt <= :to OR :to IS NULL) " +
           "ORDER BY e.triggeredAt DESC")
    Page<AlertEvent> findByRuleIdAndTimeRange(@Param("ruleId") Long ruleId,
                                                @Param("from") Instant from,
                                                @Param("to") Instant to,
                                                Pageable pageable);

    /**
     * 按状态查询
     */
    List<AlertEvent> findByStatusOrderByTriggeredAtDesc(String status);

    /**
     * 按规则 ID 查询全部事件
     */
    List<AlertEvent> findByRuleIdOrderByTriggeredAtDesc(Long ruleId);

    /**
     * T-B：统计某规则某状态的事件数（用于抑制计数）
     */
    long countByRuleIdAndStatus(Long ruleId, String status);

    boolean existsByRuleIdAndStatusIn(Long ruleId, List<String> statuses);

    /**
     * T-B：查询某规则处于给定状态集合中的事件（按触发时间倒序），用于状态机恢复判定
     */
    List<AlertEvent> findByRuleIdAndStatusInOrderByTriggeredAtDesc(
            @Param("ruleId") Long ruleId,
            @Param("statuses") java.util.List<String> statuses);

    List<AlertEvent> findByRuleIdAndSystemKeyAndStatusInOrderByTriggeredAtDesc(
            Long ruleId,
            String systemKey,
            List<String> statuses);

    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE AlertEvent e SET e.status = 'ACKED', e.ackBy = :actor, e.ackAt = :ackAt, e.ackNote = :note "
            + "WHERE e.id = :id AND e.systemKey = :systemKey AND UPPER(e.status) = 'FIRING'")
    int acknowledgeFiring(@Param("id") Long id, @Param("systemKey") String systemKey,
                          @Param("actor") String actor, @Param("ackAt") Instant ackAt,
                          @Param("note") String note);

    Optional<AlertEvent> findByIdAndSystemKey(Long id, String systemKey);

    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE AlertEvent e SET e.status = 'RESOLVED', "
            + "e.resolvedAt = COALESCE(e.resolvedAt, :resolvedAt), e.resolveReason = :reason "
            + "WHERE e.id = :id AND (e.status IS NULL OR UPPER(e.status) <> 'RESOLVED')")
    int resolveUnresolved(@Param("id") Long id, @Param("resolvedAt") Instant resolvedAt,
                          @Param("reason") AlertEvent.ResolveReason reason);

    @Modifying(flushAutomatically = true)
    @Query("UPDATE AlertEvent e SET e.status = 'RESOLVED', e.resolvedAt = :resolvedAt, "
            + "e.resolveReason = :reason WHERE e.ruleId = :ruleId AND e.status IN ('FIRING', 'ACKED')")
    int resolveOpenForRule(@Param("ruleId") Long ruleId, @Param("resolvedAt") Instant resolvedAt,
                           @Param("reason") AlertEvent.ResolveReason reason);

    boolean existsByFingerprint(String fingerprint);

    Optional<AlertEvent> findFirstByFingerprint(String fingerprint);
}
