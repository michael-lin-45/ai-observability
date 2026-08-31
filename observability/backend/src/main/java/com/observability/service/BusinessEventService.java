package com.observability.service;

import com.observability.dto.BusinessEventIngestRequest;
import com.observability.model.BusinessEvent;
import com.observability.repository.BusinessEventRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

/**
 * 业务埋点入库服务 — 将前端埋点映射为 {@link BusinessEvent} 实体并落库。
 *
 * <p>复用既有 JPA 管线，不引入新摄入链路；Core 侧无需改动。
 */
@Slf4j
@Service
public class BusinessEventService {

    private final BusinessEventRepository repository;
    private final BusinessEventMetricProjector metricProjector;

    public BusinessEventService(BusinessEventRepository repository,
                                BusinessEventMetricProjector metricProjector) {
        this.repository = repository;
        this.metricProjector = metricProjector;
    }

    /**
     * 入库一条业务埋点事件。
     *
     * @param req 前端上报的埋点请求（已通过 Controller 层必填维度校验）
     */
    @Transactional
    public boolean ingest(BusinessEventIngestRequest req) {
        String eventId = normalize(req.getEventId());
        if (eventId != null && repository.existsByEventId(eventId)) {
            return false;
        }

        BusinessEvent entity = new BusinessEvent();
        entity.setEventId(eventId);
        entity.setSessionId(req.getSessionId());
        entity.setTraceId(req.getTraceId());
        entity.setUserId(req.getUserId());
        entity.setAgent(req.getAgent());
        entity.setEventType(req.getEventType());
        entity.setCardType(req.getCardType());
        entity.setSource(req.getSource());
        entity.setChannel(req.getChannel());
        entity.setPage(req.getPage());
        entity.setDurationMs(req.getDurationMs());
        entity.setResult(req.getResult());
        entity.setAppVersion(req.getAppVersion());
        entity.setEndpoint(req.getEndpoint());
        entity.setCreatedAt(parseTs(req.getTs()));
        try {
            repository.saveAndFlush(entity);
        } catch (DataIntegrityViolationException duplicateRace) {
            if (eventId != null && repository.existsByEventId(eventId)) {
                return false;
            }
            throw duplicateRace;
        }
        metricProjector.project(entity);
        log.debug("[BusinessEvent] ingested eventType={}", req.getEventType());
        return true;
    }

    private static String normalize(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    /** Parse an ISO-8601 instant; absent or invalid legacy values use server receipt time. */
    private Instant parseTs(String ts) {
        if (ts == null || ts.isBlank()) return Instant.now();
        try {
            return Instant.parse(ts);
        } catch (Exception e) {
            return Instant.now();
        }
    }
}
