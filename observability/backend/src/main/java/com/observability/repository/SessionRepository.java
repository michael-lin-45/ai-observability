package com.observability.repository;

import com.observability.model.Session;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Session Repository — 会话聚合查询
 */
@Repository
public interface SessionRepository extends JpaRepository<Session, Long>, JpaSpecificationExecutor<Session> {

    /**
     * 按 sessionId 精确查询
     */
    Optional<Session> findBySessionId(String sessionId);

    Optional<Session> findBySystemKeyAndProducerAndSessionId(String systemKey, String producer, String sessionId);

    /**
     * Sessions belong to exactly one (system, producer, session) identity: deleting by the bare
     * session id would erase another system's projection of the same id (design §N.1.2).
     */
    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM Session s WHERE s.systemKey = :systemKey AND s.producer = :producer "
            + "AND s.sessionId = :sessionId")
    int deleteBySystemKeyAndProducerAndSessionId(@Param("systemKey") String systemKey,
                                                 @Param("producer") String producer,
                                                 @Param("sessionId") String sessionId);

    @Query("SELECT s FROM Session s WHERE s.systemKey IN :systems AND s.startTime >= :from AND s.startTime <= :to ORDER BY s.startTime DESC")
    List<Session> findScopedByTimeRange(@Param("systems") java.util.Collection<String> systems,
            @Param("from") Instant from,@Param("to") Instant to);

    /** Cohort enters within [from,to), and every stage uses that exact session identity. */
    @Query("""
            SELECT s.systemKey, count(s),
                   sum(case when exists (select t.id from SessionTurn t
                       where t.systemKey = s.systemKey and t.producer = s.producer and t.sessionId = s.sessionId
                         and t.timestamp >= s.startTime and t.timestamp < :to) then 1 else 0 end),
                   sum(case when exists (select t.id from SessionTurn t
                       where t.systemKey = s.systemKey and t.producer = s.producer and t.sessionId = s.sessionId
                         and t.timestamp >= s.startTime and t.timestamp < :to
                         and length(trim(t.aiResponse)) > 0) then 1 else 0 end),
                   sum(case when exists (select t.id from SessionTurn t
                       where t.systemKey = s.systemKey and t.producer = s.producer and t.sessionId = s.sessionId
                         and t.timestamp >= s.startTime and t.timestamp < :to and t.status = 'completed'
                         and length(trim(t.aiResponse)) > 0) then 1 else 0 end)
            FROM Session s
            WHERE s.systemKey IN :systems AND s.startTime >= :from AND s.startTime < :to
            GROUP BY s.systemKey ORDER BY s.systemKey
            """)
    List<Object[]> insightSessionActivity(@Param("systems") List<String> systems,
            @Param("from") Instant from, @Param("to") Instant to);

    /** Profiles use the last recorded turn before the window closes for the same entering cohort. */
    @Query("""
            SELECT t.intent, t.status, (select count(round.id) from SessionTurn round
                   where round.systemKey = s.systemKey and round.producer = s.producer and round.sessionId = s.sessionId
                     and round.timestamp >= s.startTime and round.timestamp < :to)
            FROM Session s
            LEFT JOIN SessionTurn t ON t.systemKey = s.systemKey and t.producer = s.producer and t.sessionId = s.sessionId
                 and t.timestamp >= s.startTime and t.timestamp < :to
            WHERE s.systemKey IN :systems AND s.startTime >= :from AND s.startTime < :to
              AND NOT EXISTS (select reply.id from SessionTurn reply
                   where reply.systemKey = s.systemKey and reply.producer = s.producer and reply.sessionId = s.sessionId
                     and reply.timestamp >= s.startTime and reply.timestamp < :to
                     and reply.status = 'completed' and length(trim(reply.aiResponse)) > 0)
              AND (t.id IS NULL OR NOT EXISTS (select later.id from SessionTurn later
                   where later.systemKey = s.systemKey and later.producer = s.producer and later.sessionId = s.sessionId
                     and later.timestamp >= s.startTime and later.timestamp < :to
                     and (later.timestamp > t.timestamp or (later.timestamp = t.timestamp and later.id > t.id))))
            ORDER BY s.id
            """)
    List<Object[]> insightIncompleteReplyProfile(@Param("systems") List<String> systems,
            @Param("from") Instant from, @Param("to") Instant to, Pageable limit);

    @Query("""
            SELECT s.systemKey, s.producer, s.sessionId, s.startTime,
                   COALESCE(SUM(t.durationMs), s.durationMs), s.turnCount
            FROM Session s
            LEFT JOIN SessionTurn t ON t.systemKey = s.systemKey AND t.producer = s.producer
                 AND t.sessionId = s.sessionId AND t.durationMs >= 0
            WHERE s.systemKey IN :systems
              AND s.startTime >= :from AND s.startTime < :to AND s.endTime >= s.startTime AND s.endTime < :to
              AND s.durationMs >= 0
            GROUP BY s.systemKey, s.producer, s.sessionId, s.startTime, s.durationMs, s.turnCount
            ORDER BY COALESCE(SUM(t.durationMs), s.durationMs) DESC, s.startTime DESC
            """)
    List<Object[]> insightSessionDurations(@Param("systems") List<String> systems,
            @Param("from") Instant from, @Param("to") Instant to, Pageable limit);

    /**
     * 按 sessionId 集合批量查询（0905 性能修复：trace 列表消除每 trace 一次的 session N+1 查询）
     */
    List<Session> findBySessionIdIn(java.util.Collection<String> sessionIds);

    /**
     * 按时间范围查询，分页
     */
    @Query("SELECT s FROM Session s WHERE " +
           "(s.startTime >= :from OR :from IS NULL) " +
           "AND (s.startTime <= :to OR :to IS NULL) " +
           "ORDER BY s.startTime DESC")
    Page<Session> findByTimeRange(@Param("from") Instant from,
                                  @Param("to") Instant to,
                                  Pageable pageable);

    /**
     * 按时间和状态查询
     */
    @Query("SELECT s FROM Session s WHERE " +
           "(s.startTime >= :from OR :from IS NULL) " +
           "AND (s.startTime <= :to OR :to IS NULL) " +
           "AND (s.status = :status OR :status IS NULL) " +
           "ORDER BY s.startTime DESC")
    Page<Session> findByTimeRangeAndStatus(@Param("from") Instant from,
                                            @Param("to") Instant to,
                                            @Param("status") String status,
                                            Pageable pageable);

    /**
     * 按时间范围查询（不分页，用于内存全量筛选）
     */
    @Query("SELECT s FROM Session s WHERE " +
           "(s.startTime >= :from OR :from IS NULL) " +
           "AND (s.startTime <= :to OR :to IS NULL) " +
           "ORDER BY s.startTime DESC")
    List<Session> findAllByTimeRange(@Param("from") Instant from, @Param("to") Instant to);

    /**
     * 按最近活动时间查询（endTime 缺省回退 startTime）。
     */
    @Query("SELECT s FROM Session s WHERE " +
           "COALESCE(s.endTime, s.startTime) >= :from " +
           "AND COALESCE(s.endTime, s.startTime) <= :to " +
           "ORDER BY COALESCE(s.endTime, s.startTime) DESC")
    List<Session> findAllByLastActivityBetween(@Param("from") Instant from, @Param("to") Instant to);

    /**
     * 按时间和状态查询（不分页）
     */
    @Query("SELECT s FROM Session s WHERE " +
           "(s.startTime >= :from OR :from IS NULL) " +
           "AND (s.startTime <= :to OR :to IS NULL) " +
           "AND (s.status = :status OR :status IS NULL) " +
           "ORDER BY s.startTime DESC")
    List<Session> findAllByTimeRangeAndStatus(@Param("from") Instant from,
                                              @Param("to") Instant to,
                                              @Param("status") String status);

    /**
     * 按 userId 查询会话
     */
    Page<Session> findByUserIdOrderByStartTimeDesc(String userId, Pageable pageable);

    /**
     * 统计指定时间范围内的会话数
     */
    long countByStartTimeBetween(Instant from, Instant to);

    /**
     * 按状态 + 时间范围查询（分页）
     */
    Page<Session> findByStatusAndStartTimeBetween(@Param("status") String status,
                                                   @Param("from") Instant from,
                                                   @Param("to") Instant to,
                                                   Pageable pageable);

    /**
     * 按满意度评分查询低分会话
     */
    @Query("SELECT s FROM Session s WHERE s.satisfactionRating = :rating " +
           "AND (s.startTime >= :from OR :from IS NULL) " +
           "AND (s.startTime <= :to OR :to IS NULL) " +
           "ORDER BY s.startTime DESC")
    Page<Session> findBySatisfactionRating(@Param("rating") String rating,
                                            @Param("from") Instant from,
                                            @Param("to") Instant to,
                                            Pageable pageable);

    // ==================== B1-R03：洞察链路的范围读（授权系统集合内） ====================

    /** 范围内会话计数（转化漏斗分母等）。 */
    long countBySystemKeyInAndStartTimeBetween(java.util.Collection<String> systemKeys,
                                               Instant from, Instant to);

    /** 范围内按满意度评分查询（不满意聚类）。 */
    @Query("SELECT s FROM Session s WHERE s.satisfactionRating = :rating " +
           "AND s.systemKey IN :systems " +
           "AND s.startTime >= :from AND s.startTime <= :to " +
           "ORDER BY s.startTime DESC")
    Page<Session> findScopedBySatisfactionRating(@Param("rating") String rating,
                                                 @Param("systems") java.util.Collection<String> systems,
                                                 @Param("from") Instant from,
                                                 @Param("to") Instant to,
                                                 Pageable pageable);

    /** 范围内按状态 + 时间查询（转化漏斗分子）。 */
    Page<Session> findByStatusAndSystemKeyInAndStartTimeBetween(String status,
                                                                java.util.Collection<String> systemKeys,
                                                                Instant from, Instant to,
                                                                Pageable pageable);

    /**
     * 裸 sessionId 的授权内候选页。调用方必须先把 systemKeys 收成当前授权集合，
     * 禁止先取出同 sid 的全部行再在内存里过滤（§N.7.1）。
     */
    Page<Session> findBySessionIdAndSystemKeyIn(String sessionId,
                                                java.util.Collection<String> systemKeys,
                                                Pageable pageable);

    /** 授权集合为空时，只取一条归属供审计，不把行数带回响应。 */
    @Query("SELECT s.systemKey FROM Session s WHERE s.sessionId = :sessionId ORDER BY s.systemKey ASC")
    List<String> findSystemKeysBySessionId(@Param("sessionId") String sessionId, Pageable pageable);

    /** 授权内 0 命中时，只取一条授权外系统键供审计。 */
    @Query("SELECT s.systemKey FROM Session s WHERE s.sessionId = :sessionId "
            + "AND s.systemKey NOT IN :systems ORDER BY s.systemKey ASC")
    List<String> findSystemKeysBySessionIdOutside(@Param("sessionId") String sessionId,
                                                  @Param("systems") java.util.Collection<String> systems,
                                                  Pageable pageable);
}
