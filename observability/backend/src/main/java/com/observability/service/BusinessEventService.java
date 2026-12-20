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
import java.util.List;
import java.util.Set;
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
        return ingest(req, req.getSystemKey(), req.getProducer());
    }

    @Transactional
    public boolean ingestScopedPageView(BusinessEventIngestRequest req) {
        req.setSource("demo-page-visit");
        return ingest(req, req.getSystemKey(), req.getProducer());
    }

    /** Trusted value the bank BFF stamps on every browser-proxied interaction. */
    static final String TRUSTED_BFF_SOURCE = "bff";

    /**
     * Browser interaction proxied by the bank BFF. The platform never trusts a client-supplied
     * source, so it is overwritten here; identity and system scope were already checked against
     * the directory by the controller.
     */
    @Transactional
    public boolean ingestTrustedBrowserEvent(BusinessEventIngestRequest req) {
        req.setSource(TRUSTED_BFF_SOURCE);
        return ingest(req, req.getSystemKey(), req.getProducer());
    }

    /** Server-authority answer presentation pushed by the bank dialog engine itself. */
    @Transactional
    public boolean ingestTrustedAnswerPresented(BusinessEventIngestRequest req) {
        req.setSource("server-push");
        if (req.getEventId() == null || req.getEventId().isBlank()) {
            req.setEventId(turnEventId("answer-presented", req));
        }
        return ingest(req, req.getSystemKey(), req.getProducer());
    }

    /**
     * Settled-turn push (WP-6): the bank closes an admitted turn exactly once with
     * {@code (admittedAt, technicalOutcome, inferenceStatus)}. Unlike {@link #ingestScopedOutcome}
     * this path does not require a prior {@code mbank_question_submit} or a non-blank user, because
     * a cancelled or pre-inference short-circuit turn is still a real, closable fact.
     *
     * <p>Idempotency is the deterministic {@code (systemKey, producer, turnId)} key, so a replay
     * after a bank restart is skipped instead of double counted.</p>
     */
    @Transactional
    public boolean ingestSettledTurnOutcome(BusinessEventIngestRequest req) {
        if (req == null || req.getTurnId() == null || req.getTurnId().isBlank()) {
            throw new IllegalArgumentException("settled turn requires turn_id");
        }
        req.setEventId(settledTurnId(req));
        req.setSource("settled-turn-push");
        if (req.getResult() == null || req.getResult().isBlank()) {
            req.setResult("cancelled");
        }
        return ingest(req, req.getSystemKey(), req.getProducer());
    }

    static String settledTurnId(BusinessEventIngestRequest req) {
        var turn = text(req.getSystemKey()) + "\0" + text(req.getProducer()) + "\0" + req.getTurnId().trim();
        return "settled-" + java.util.UUID.nameUUIDFromBytes(turn.getBytes(StandardCharsets.UTF_8));
    }

    private static String text(String value) {
        return value == null ? "" : value.trim();
    }

    @Transactional
    public boolean ingestScopedQuestion(BusinessEventIngestRequest req) {
        if (!matchesCurrentDemoVisit(req)) throw new UnattributedDemoTurn();
        req.setEventId(turnEventId("question", req));
        req.setSource("demo-accepted-turn");
        boolean inserted = ingest(req, req.getSystemKey(), req.getProducer());
        if (inserted) {
            recordDemoSessionEvent(req, "mbank_session_start");
            recordDemoSuggestionClick(req);
        }
        return inserted;
    }

    private boolean matchesCurrentDemoVisit(BusinessEventIngestRequest req) {
        return repository
                .findFirstByEventTypeAndSourceAndSystemKeyAndProducerAndSessionIdAndCreatedAtLessThanEqualOrderByCreatedAtDescIdDesc(
                        "mbank_page_view", "demo-page-visit",
                        req.getSystemKey(), req.getProducer(), req.getSessionId(), Instant.now())
                .map(BusinessEvent::getUserId).filter(req.getUserId()::equals).isPresent();
    }

    private static final Set<String> ADMITTED_BROWSER_EVENTS = Set.of(
            "mbank_suggestion_impression", "mbank_suggestion_click",
            "mbank_result_card_impression", "mbank_result_card_click",
            "mbank_business_flow_started", "mbank_business_flow_completed");

    /**
     * A browser event can enter the metric funnel only when this session was
     * already admitted by the bank. The system and producer come from that
     * visit, never from the anonymous payload. Unmatched events stay quarantined.
     */
    @Transactional
    public boolean ingestAdmittedBrowserEvent(BusinessEventIngestRequest req) {
        if (req == null || req.getSessionId() == null || req.getSessionId().isBlank()
                || !ADMITTED_BROWSER_EVENTS.contains(req.getEventType())) {
            return false;
        }
        AdmittedVisit visit = admittedVisit(req.getSessionId());
        if (visit == null) {
            return false;
        }
        if (req.getUserId() != null && !req.getUserId().isBlank() && !visit.userId().equals(req.getUserId())) {
            return false;
        }
        req.setUserId(visit.userId());
        req.setSystemKey(visit.systemKey());
        req.setProducer(visit.producer());
        req.setSource("admitted-browser-event");
        ingest(req, visit.systemKey(), visit.producer());
        return true;
    }

    private AdmittedVisit admittedVisit(String sessionId) {
        AdmittedVisit fromPage = uniqueVisit(repository.findByEventTypeAndSourceAndSessionId(
                "mbank_page_view", "demo-page-visit", sessionId));
        if (fromPage != null) {
            return fromPage;
        }
        return uniqueVisit(repository.findByEventTypeAndSourceAndSessionId(
                "mbank_question_submit", "demo-accepted-turn", sessionId));
    }

    private static AdmittedVisit uniqueVisit(List<BusinessEvent> events) {
        AdmittedVisit matched = null;
        if (events == null) {
            return null;
        }
        for (BusinessEvent event : events) {
            if (event.getSystemKey() == null || event.getSystemKey().isBlank()
                    || event.getProducer() == null || event.getProducer().isBlank()
                    || event.getUserId() == null || event.getUserId().isBlank()) {
                continue;
            }
            AdmittedVisit candidate = new AdmittedVisit(event.getSystemKey(), event.getProducer(), event.getUserId());
            if (matched == null) {
                matched = candidate;
            } else if (!matched.equals(candidate)) {
                return null;
            }
        }
        return matched;
    }

    private record AdmittedVisit(String systemKey, String producer, String userId) { }

    @Transactional
    public boolean ingestScopedSuggestionImpression(BusinessEventIngestRequest req) {
        if (!matchesCurrentDemoVisit(req)) throw new UnattributedDemoTurn();
        req.setEventId("suggestion-impression-" + req.getExposureId());
        req.setSource("demo-suggestion-visibility");
        return ingest(req, req.getSystemKey(), req.getProducer());
    }

    @Transactional
    public boolean ingestScopedSessionInterruption(BusinessEventIngestRequest req) {
        if (!matchesCurrentDemoVisit(req)) throw new UnattributedDemoTurn();
        var admitted = repository
                .findFirstByEventTypeAndSourceAndSystemKeyAndProducerAndSessionIdAndCreatedAtLessThanEqualOrderByCreatedAtDescIdDesc(
                        "mbank_question_submit", "demo-accepted-turn", req.getSystemKey(), req.getProducer(),
                        req.getSessionId(), Instant.now())
                .filter(event -> req.getUserId().equals(event.getUserId()))
                .filter(event -> event.getCreatedAt().isAfter(Instant.now().minusSeconds(300)))
                .orElseThrow(UnattributedDemoTurn::new);
        req.setTurnId(admitted.getTurnId());
        req.setEventId(turnEventId("session-interrupted", req));
        req.setSource("demo-client-interruption");
        req.setResult("cancelled");
        return ingest(req, req.getSystemKey(), req.getProducer());
    }

    private void recordDemoSuggestionClick(BusinessEventIngestRequest turn) {
        if (turn.getExposureId() == null || turn.getSuggestionId() == null
                || !turn.getExposureId().matches("[A-Za-z0-9_-]{1,80}")) return;
        repository.findByEventId(turn.getSystemKey() + ":suggestion-impression-" + turn.getExposureId())
                .filter(event -> "demo-suggestion-visibility".equals(event.getSource()))
                .filter(event -> turn.getProducer().equals(event.getProducer())
                        && turn.getSessionId().equals(event.getSessionId())
                        && turn.getUserId().equals(event.getUserId())
                        && turn.getSuggestionId().equals(event.getSuggestionId()))
                .filter(event -> event.getCreatedAt().isAfter(Instant.now().minusSeconds(300)))
                .ifPresent(exposure -> {
                    var click = new BusinessEventIngestRequest();
                    click.setEventId(turnEventId("suggestion-click", turn));
                    click.setEventType("mbank_suggestion_click");
                    click.setSessionId(turn.getSessionId());
                    click.setUserId(turn.getUserId());
                    click.setSource("demo-suggestion-accepted-turn");
                    click.setTurnId(turn.getTurnId());
                    click.setPage(exposure.getPage());
                    click.setChannel(turn.getChannel());
                    click.setSuggestionId(exposure.getSuggestionId());
                    click.setExposureId(exposure.getExposureId());
                    ingest(click, turn.getSystemKey(), turn.getProducer());
                });
    }

    @Transactional
    public boolean ingestScopedOutcome(BusinessEventIngestRequest req) {
        boolean accepted = repository.findByEventId(req.getSystemKey() + ":" + turnEventId("question", req))
                .filter(event -> "demo-accepted-turn".equals(event.getSource()))
                .filter(event -> req.getProducer().equals(event.getProducer()))
                .map(BusinessEvent::getUserId).filter(req.getUserId()::equals).isPresent();
        if (!accepted) throw new UnattributedDemoTurn();
        req.setEventId(turnEventId("outcome", req));
        req.setSource("demo-terminal-turn");
        boolean inserted = ingest(req, req.getSystemKey(), req.getProducer());
        if (inserted && ("completed".equals(req.getResult()) || "chitchat".equals(req.getResult()))) {
            recordDemoSessionEvent(req, "mbank_session_complete");
        }
        return inserted;
    }

    private void recordDemoSessionEvent(BusinessEventIngestRequest turn, String type) {
        var session = new BusinessEventIngestRequest();
        boolean complete = "mbank_session_complete".equals(type);
        session.setEventId(complete ? turnEventId(type, turn) : type + "-" + turn.getSessionId());
        session.setEventType(type);
        session.setSessionId(turn.getSessionId());
        if (complete) session.setTurnId(turn.getTurnId());
        session.setUserId(turn.getUserId());
        session.setChannel(turn.getChannel());
        session.setSource(turn.getSource());
        ingest(session, turn.getSystemKey(), turn.getProducer());
    }

    private static String turnEventId(String prefix, BusinessEventIngestRequest req) {
        var turn = req.getSessionId() + "\0" + req.getTurnId();
        return prefix + "-" + java.util.UUID.nameUUIDFromBytes(turn.getBytes(StandardCharsets.UTF_8));
    }

    public static final class UnattributedDemoTurn extends RuntimeException { }

    private boolean ingest(BusinessEventIngestRequest req, String system, String producer) {
        if (!com.observability.ingest.SystemIdentifiers.system(system)
                || !com.observability.ingest.SystemIdentifiers.producer(producer)) {
            throw new IllegalArgumentException("Business event requires system and producer");
        }
        String id = normalize(req.getEventId());
        String eventId = id == null ? null : system + ":" + id;
        if (eventId != null && repository.existsByEventId(eventId)) {
            return false;
        }

        BusinessEvent entity = new BusinessEvent();
        entity.setEventId(eventId);
        entity.setSystemKey(system);
        entity.setProducer(producer);
        entity.setSessionId(req.getSessionId());
        entity.setTraceId(req.getTraceId());
        entity.setUserId(countableIdentity(req.getUserId()));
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
        entity.setAdmittedAt(parseSettledInstant(req.getAdmittedAt()));
        entity.setTechnicalOutcome(normalize(req.getTechnicalOutcome()));
        entity.setInferenceStatus(normalize(req.getInferenceStatus()));
        Instant createdAt = Instant.now();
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

    /**
     * A display placeholder is not an identity. {@code unknown} / {@code 未采集} are what the
     * client shows when it has no user, so storing them would inflate every distinct-visitor
     * count (WP-7). Unknown identities stay NULL and are excluded by countable-user filters.
     */
    static String countableIdentity(String userId) {
        String trimmed = normalize(userId);
        if (trimmed == null) {
            return null;
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        return "unknown".equals(lower) || "未采集".equals(trimmed) ? null : trimmed;
    }

    /** Strict parse: a settled closure without a usable admission instant is not a fact. */
    private static Instant parseSettledInstant(String value) {
        String trimmed = normalize(value);
        if (trimmed == null) {
            return null;
        }
        try {
            return Instant.parse(trimmed);
        } catch (Exception invalid) {
            return null;
        }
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
