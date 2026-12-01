package com.observability.service;

import com.observability.dto.BusinessEventIngestRequest;
import com.observability.model.BusinessEvent;
import com.observability.model.AnswerPresented;
import com.observability.repository.BusinessEventRepository;
import com.observability.repository.AnswerPresentedRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;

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
    private final AnswerPresentedRepository answerPresentedRepository;

    public BusinessEventService(BusinessEventRepository repository,
                                BusinessEventMetricProjector metricProjector) {
        this(repository, metricProjector, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public BusinessEventService(BusinessEventRepository repository,
                                BusinessEventMetricProjector metricProjector,
                                AnswerPresentedRepository answerPresentedRepository) {
        this.repository = repository;
        this.metricProjector = metricProjector;
        this.answerPresentedRepository = answerPresentedRepository;
    }

    /**
     * 入库一条业务埋点事件。
     *
     * @param req 前端上报的埋点请求（已通过 Controller 层必填维度校验）
     */
    @Transactional
    public boolean ingest(BusinessEventIngestRequest req) {
        return ingest(req, null, null);
    }

    @Transactional
    public boolean ingestScopedPageView(BusinessEventIngestRequest req) {
        return ingest(req, req.getSystemKey(), req.getProducer());
    }

    private boolean ingest(BusinessEventIngestRequest req, String system, String producer) {
        String eventId = system == null ? normalize(req.getEventId()) : system + ":" + req.getEventId();
        if (eventId != null && repository.existsByEventId(eventId)) {
            return false;
        }

        BusinessEvent entity = new BusinessEvent();
        entity.setEventId(eventId);
        entity.setSystemKey(system);
        entity.setProducer(producer);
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
        entity.setTurnId(normalize(req.getTurnId()));
        entity.setSuggestionId(normalize(req.getSuggestionId()));
        entity.setExposureId(normalize(req.getExposureId()));
        entity.setPosition(req.getPosition());
        entity.setSearchId(normalize(req.getSearchId()));
        entity.setCardId(normalize(req.getCardId()));
        entity.setFlowId(normalize(req.getFlowId()));
        entity.setBusinessType(normalize(req.getBusinessType()));
        entity.setActionType(normalize(req.getActionType()));
        entity.setOutcomeReason(normalize(req.getOutcomeReason()));
        Instant createdAt = system == null ? parseTs(req.getTs()) : Instant.now();
        entity.setCreatedAt(createdAt);
        try {
            repository.saveAndFlush(entity);
        } catch (DataIntegrityViolationException duplicateRace) {
            if (eventId != null && repository.existsByEventId(eventId)) {
                return false;
            }
            throw duplicateRace;
        }
        if ("mbank_answer_presented".equals(req.getEventType())) {
            if (answerPresentedRepository == null) {
                throw new IllegalStateException("answer_presented repository is unavailable");
            }
            AnswerPresented presented = AnswerPresented.builder()
                    .eventId(eventId)
                    .sessionId(req.getSessionId().trim())
                    .turnId(req.getTurnId().trim())
                    .answerId(req.getAnswerId().trim())
                    .userIdHash(userHash(req.getUserId(), req.getSessionId()))
                    .intent(normalize(req.getIntent()))
                    .answerStatus(req.getAnswerStatus().trim().toUpperCase(Locale.ROOT))
                    .presentedAt(createdAt)
                    .presentationVersion(req.getPresentationVersion())
                    .source(normalize(req.getSource()))
                    .appVersion(normalize(req.getAppVersion()))
                    .build();
            answerPresentedRepository.saveAndFlush(presented);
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

    private static String userHash(String userId, String sessionId) {
        String identity = userId == null || userId.isBlank()
                ? "anonymous:" + (sessionId == null ? "" : sessionId.trim())
                : userId.trim();
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256")
                    .digest(identity.getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder(bytes.length * 2);
            for (byte item : bytes) {
                result.append(String.format(Locale.ROOT, "%02x", item));
            }
            return result.toString();
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }
}
