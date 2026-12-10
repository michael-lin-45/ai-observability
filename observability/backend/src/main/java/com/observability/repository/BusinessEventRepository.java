package com.observability.repository;

import com.observability.model.BusinessEvent;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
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

    List<BusinessEvent> findByEventTypeAndSourceAndSessionId(String eventType, String source, String sessionId);

    /** 按 event_type + 时间范围计数（getEventCount 核心方法） */
    long countByEventTypeAndCreatedAtBetween(String eventType, Instant from, Instant to);

    /** 按 event_type 总计数（seed 幂等判断） */
    long countByEventType(String eventType);

    List<BusinessEvent> findByCreatedAtGreaterThanEqualAndCreatedAtLessThanEqual(Instant from, Instant to);

    @org.springframework.data.jpa.repository.Query("""
            SELECT e.systemKey, e.page, count(e), count(distinct nullif(trim(e.userId), ''))
            FROM BusinessEvent e
            WHERE e.systemKey IN :systems AND e.producer IS NOT NULL AND e.eventId IS NOT NULL
              AND e.eventType = 'mbank_page_view' AND e.page IS NOT NULL
              AND e.createdAt >= :from AND e.createdAt < :to
            GROUP BY e.systemKey, e.page ORDER BY e.systemKey, e.page
            """)
    List<Object[]> insightPageViews(@org.springframework.data.repository.query.Param("systems") List<String> systems,
            @org.springframework.data.repository.query.Param("from") Instant from,
            @org.springframework.data.repository.query.Param("to") Instant to);

    @org.springframework.data.jpa.repository.Query("""
            SELECT e FROM BusinessEvent e
            WHERE e.systemKey IN :systems AND e.source = 'bound' AND e.cardType = 'WEALTH_PRODUCT'
              AND e.createdAt >= :from AND e.createdAt < :to
              AND e.eventType IN ('mbank_result_card_impression', 'mbank_result_card_click',
                                 'mbank_business_flow_started', 'mbank_business_flow_completed')
            ORDER BY e.createdAt, e.id
            """)
    List<BusinessEvent> insightPurchaseEvents(@org.springframework.data.repository.query.Param("systems") List<String> systems,
            @org.springframework.data.repository.query.Param("from") Instant from,
            @org.springframework.data.repository.query.Param("to") Instant to, Pageable limit);
}
