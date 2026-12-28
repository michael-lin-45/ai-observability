package com.observability.repository;

import com.observability.model.BusinessEvent;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;

/**
 * 业务埋点事件 Repository。
 */
@Repository
public interface BusinessEventRepository extends JpaRepository<BusinessEvent, Long> {

    boolean existsByEventId(String eventId);

    java.util.Optional<BusinessEvent> findByEventId(String eventId);

    List<BusinessEvent> findTop2ByEventTypeAndSystemKeyAndProducerAndSessionIdAndProductCodeAndCreatedAtBetween(
            String eventType, String systemKey, String producer, String sessionId, String productCode, Instant from, Instant to);

    java.util.Optional<BusinessEvent>
            findFirstByEventTypeAndSourceAndSystemKeyAndProducerAndSessionIdAndCreatedAtLessThanEqualOrderByCreatedAtDescIdDesc(
                    String eventType, String source, String systemKey, String producer, String sessionId, Instant at);

    /** 按 event_type 查询全部（聚合时由 Service 内存按时间/维度过滤） */
    List<BusinessEvent> findByEventType(String eventType);

    /**
     * 2026-12-14：会话投影缺 user_id_token 时的兜底（Jiuwen 生产者把用户身份放在业务事件而非
     * 会话事实里，列表 User ID 显示 unknown）。取该会话最近一条带真实用户的事件。
     */
    @Query("select e.userId from BusinessEvent e "
            + "where e.sessionId = :sessionId "
            + "and e.userId is not null and trim(e.userId) <> '' "
            + "and lower(trim(e.userId)) not in ('unknown', '未采集') "
            + "order by e.createdAt desc, e.id desc")
    List<String> findKnownUserIdsBySessionId(@org.springframework.data.repository.query.Param("sessionId") String sessionId);

    List<BusinessEvent> findByEventTypeAndSourceAndSessionId(String eventType, String source, String sessionId);

    /** 按 event_type + 时间范围计数（getEventCount 核心方法） */
    long countByEventTypeAndCreatedAtBetween(String eventType, Instant from, Instant to);

    /** 按 event_type 总计数（seed 幂等判断） */
    long countByEventType(String eventType);

    List<BusinessEvent> findByCreatedAtGreaterThanEqualAndCreatedAtLessThanEqual(Instant from, Instant to);

    /**
     * Page visits within a chosen window, restricted to countable visitors (WP-7).
     *
     * <p>The filter is the SQL form of {@code BusinessEventFunnelQuery.countableUser}: a blank,
     * {@code unknown}, {@code 未采集}, {@code test-*} or {@code ui-user-ephemeral*} identity is a
     * probe/placeholder, not a visitor. Without it the insight header counted automation traffic
     * that the platform dashboard (USG-001) had already excluded.</p>
     */
    @org.springframework.data.jpa.repository.Query("""
            SELECT e.systemKey, e.page, count(e), count(distinct trim(e.userId))
            FROM BusinessEvent e
            WHERE e.systemKey IN :systems AND e.producer IS NOT NULL AND e.eventId IS NOT NULL
              AND e.eventType = 'mbank_page_view' AND e.page IS NOT NULL
              AND e.createdAt >= :from AND e.createdAt < :to
              AND e.userId IS NOT NULL AND trim(e.userId) <> ''
              AND lower(trim(e.userId)) <> 'unknown'
              AND trim(e.userId) <> '未采集'
              AND lower(trim(e.userId)) NOT LIKE 'test-%'
              AND lower(trim(e.userId)) NOT LIKE 'ui-user-ephemeral%'
            GROUP BY e.systemKey, e.page ORDER BY e.systemKey, e.page
            """)
    List<Object[]> insightPageViews(@org.springframework.data.repository.query.Param("systems") List<String> systems,
            @org.springframework.data.repository.query.Param("from") Instant from,
            @org.springframework.data.repository.query.Param("to") Instant to);

    /**
     * Product purchase candidates for the three-step funnel (WP-2).
     *
     * <p>Any trusted write counts ({@code producer} and {@code eventId} present), so the ordinary
     * BFF machine channel and the legacy {@code bound} channel both feed the funnel while
     * anonymously quarantined rows never do. The card-type filter is a product-card set instead of
     * the old wealth-only constant.</p>
     */
    @org.springframework.data.jpa.repository.Query("""
            SELECT e FROM BusinessEvent e
            WHERE e.systemKey IN :systems
              AND e.producer IS NOT NULL AND e.eventId IS NOT NULL
              AND e.createdAt >= :from AND e.createdAt < :to
              AND e.eventType IN ('mbank_result_card_impression', 'mbank_result_card_click',
                                  'mbank_business_flow_started', 'mbank_business_flow_completed')
              AND (
                e.cardType IN ('WEALTH_PRODUCT', 'FUND_PRODUCT', 'PRODUCT')
                OR e.businessType IN ('WEALTH_PURCHASE', 'fund_purchase', 'product_purchase')
              )
            ORDER BY e.createdAt ASC, e.id ASC
            """)
    List<BusinessEvent> insightPurchaseEvents(@org.springframework.data.repository.query.Param("systems") List<String> systems,
            @org.springframework.data.repository.query.Param("from") Instant from,
            @org.springframework.data.repository.query.Param("to") Instant to, Pageable limit);

    @Query("""
            SELECT e FROM BusinessEvent e
            WHERE e.systemKey IN :systems AND e.createdAt >= :from AND e.createdAt < :to
              AND e.eventType = 'mbank_turn_outcome' AND (e.source IS NULL OR e.source <> 'settled-turn-push')
              AND e.turnId IS NOT NULL AND e.sessionId IS NOT NULL
            ORDER BY e.createdAt ASC, e.id ASC
            """)
    List<BusinessEvent> insightTurnResults(@org.springframework.data.repository.query.Param("systems") List<String> systems,
            @org.springframework.data.repository.query.Param("from") Instant from,
            @org.springframework.data.repository.query.Param("to") Instant to, Pageable limit);

    /**
     * Closed turns for RUN-016 / AGT-002 (WP-6). A row is a fact only when the bank pushed all
     * three closure fields; it is bucketed by the server-side admission instant, not the client
     * clock and not the settlement time.
     */
    @org.springframework.data.jpa.repository.Query("""
            SELECT e.systemKey, e.producer, e.admittedAt, e.technicalOutcome, e.inferenceStatus, e.createdAt
            FROM BusinessEvent e
            WHERE e.eventType = 'mbank_turn_outcome'
              AND e.systemKey IN :systems
              AND e.producer IS NOT NULL AND e.eventId IS NOT NULL
              AND e.admittedAt IS NOT NULL
              AND e.technicalOutcome IS NOT NULL
              AND e.inferenceStatus IS NOT NULL
              AND e.admittedAt >= :from AND e.admittedAt <= :to
            ORDER BY e.admittedAt ASC, e.id ASC
            """)
    List<Object[]> settledTurnOutcomes(
            @org.springframework.data.repository.query.Param("systems") List<String> systems,
            @org.springframework.data.repository.query.Param("from") Instant from,
            @org.springframework.data.repository.query.Param("to") Instant to);
}

