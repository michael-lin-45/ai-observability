package com.observability.repository;

import com.observability.model.SessionTurn;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;

/**
 * SessionTurn Repository — 会话轮次明细查询
 */
@Repository
public interface SessionTurnRepository extends JpaRepository<SessionTurn, Long> {

    /** Restrict the join to the actual page, including legacy rows with no producer. */
    @Query("""
            SELECT new com.observability.repository.SessionListTurn(
                t.systemKey, t.producer, t.sessionId, t.intent, t.durationMs, t.tokens, t.traceId, t.agentPath)
            FROM Session s JOIN SessionTurn t
              ON t.systemKey = s.systemKey AND t.sessionId = s.sessionId
             AND (t.producer = s.producer OR (t.producer IS NULL AND s.producer IS NULL))
            WHERE s.id IN :sessionRowIds
            ORDER BY t.turnNumber, t.id
            """)
    List<SessionListTurn> findListFieldsForSessionRows(@Param("sessionRowIds") List<Long> sessionRowIds);

    /**
     * 按 sessionId 查询所有轮次，按 turnNumber 升序
     */
    List<SessionTurn> findBySessionIdOrderByTurnNumberAsc(String sessionId);

    /**
     * B1-R03：范围内按 sessionId 查询轮次 —— 同一 sessionId 可被多系统投影，
     * 人类根因分析只读授权系统内的轮次；他域会话与「不存在」同形（空轮次）。
     */
    List<SessionTurn> findBySessionIdAndSystemKeyInOrderByTurnNumberAsc(
            String sessionId, java.util.Collection<String> systemKeys);

    /**
     * 按 traceId 查询轮次
     */
    @Query("""
            SELECT DISTINCT t.systemKey, t.traceId, t.intent FROM SessionTurn t
            WHERE t.systemKey IN :systems AND t.timestamp >= :from AND t.timestamp < :to
              AND t.traceId IS NOT NULL AND trim(t.traceId) <> ''
              AND t.intent IS NOT NULL AND trim(t.intent) <> ''
            """)
    List<Object[]> insightTraceIntents(@Param("systems") java.util.Collection<String> systems,
            @Param("from") java.time.Instant from, @Param("to") java.time.Instant to);

    @Query("""
            SELECT t.systemKey, t.intent, count(t),
                   sum(case when t.confidence >= 0.0 and t.confidence <= 1.0 then 1 else 0 end),
                   avg(case when t.confidence >= 0.0 and t.confidence <= 1.0 then t.confidence else null end)
            FROM SessionTurn t
            WHERE t.systemKey IN :systems AND t.timestamp >= :from AND t.timestamp < :to
              AND t.intent IS NOT NULL AND trim(t.intent) <> '' AND upper(t.intent) <> 'UNKNOWN'
            GROUP BY t.systemKey, t.intent ORDER BY t.systemKey, t.intent
            """)
    List<Object[]> insightIntentObservations(@Param("systems") List<String> systems,
            @Param("from") java.time.Instant from, @Param("to") java.time.Instant to);

    @Query("""
            SELECT t.systemKey, t.intent, t.confidence,
                   case when exists (select other.id from SessionTurn other
                        where other.systemKey = t.systemKey and other.traceId = t.traceId and other.id <> t.id)
                        then null else t.traceId end
            FROM SessionTurn t
            WHERE t.systemKey IN :systems AND t.timestamp >= :from AND t.timestamp < :to
              AND t.intent IS NOT NULL AND trim(t.intent) <> '' AND upper(t.intent) <> 'UNKNOWN'
            ORDER BY t.id
            """)
    List<Object[]> insightRouteAgentTurns(@Param("systems") List<String> systems,
            @Param("from") Instant from, @Param("to") Instant to, org.springframework.data.domain.Pageable limit);

    List<SessionTurn> findByTraceId(String traceId);

    List<SessionTurn> findBySystemKeyAndProducerAndSessionIdAndTraceId(
            String systemKey,String producer,String sessionId,String traceId);

    /** Query answer facts for the governed feedback projection window. */
    @Query("SELECT t FROM SessionTurn t WHERE t.timestamp >= :from AND t.timestamp <= :to "
            + "ORDER BY t.timestamp ASC")
    List<SessionTurn> findAllByTimestampBetween(@Param("from") Instant from, @Param("to") Instant to);

    /**
     * 统计指定会话的轮次数
     */
    long countBySessionId(String sessionId);

    @Modifying
    @Query("DELETE FROM SessionTurn t WHERE t.sessionId = :sessionId")
    int deleteBySessionId(@Param("sessionId") String sessionId);

    /**
     * Turn rows belong to exactly one (system, producer, session) identity: deleting by the bare
     * session id would erase another system's projection of the same id.
     */
    @Modifying
    @Query("DELETE FROM SessionTurn t WHERE t.systemKey = :systemKey AND t.producer = :producer "
            + "AND t.sessionId = :sessionId")
    int deleteByIdentity(@Param("systemKey") String systemKey,
                         @Param("producer") String producer,
                         @Param("sessionId") String sessionId);

    List<SessionTurn> findBySystemKeyAndProducerAndSessionIdOrderByTurnNumberAsc(
            String systemKey, String producer, String sessionId);

    /**
     * 批量按 (systemKey, sessionId) 拉取当前页全部会话轮次（调用方按 systemKey+producer+sessionId 三元组分组，
     * 消除会话列表每页 10~200 次 N+1 查询，且绝不跨系统/跨 producer 混淆）。
     */
    List<SessionTurn> findBySystemKeyInAndSessionIdInOrderByTurnNumberAsc(
            java.util.Collection<String> systemKeys, java.util.Collection<String> sessionIds);
}
