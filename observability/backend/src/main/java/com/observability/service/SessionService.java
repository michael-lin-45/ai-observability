package com.observability.service;

import com.observability.dto.ApiResponse;
import com.observability.model.Session;
import com.observability.model.SessionTurn;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.repository.SpanRepository;
import com.observability.session.SessionRequestAttempt;
import com.observability.session.SpringProductSessionReceipt;
import com.observability.session.SpringTransferSessionReceipt;
import com.observability.model.SpanEntity;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.DeserializationFeature;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * 会话查询服务 — 列表 + 详情
 */
@Slf4j
@Service
public class SessionService {

    /** 全局时区：北京时间（东八区）。所有面向前端的 Instant 展示均按此时区格式化。 */
    private static final ZoneId BEIJING = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter BJ_FMT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(BEIJING);
    /** 裸 ID 多命中候选页。默认 20，上限 50；响应不回显这个上限。 */
    public static final int CANDIDATE_PAGE_SIZE = 20;
    public static final int CANDIDATE_PAGE_MAX = 50;
    private static final Sort CANDIDATE_SORT = Sort.by(
            Sort.Order.asc("systemKey"), Sort.Order.asc("producer"));

    private final SessionRepository sessionRepository;
    private final SessionTurnRepository sessionTurnRepository;
    private final SpanRepository spanRepository;
    private final ObjectMapper attributeMapper = new ObjectMapper();
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private SettingsService settingsService;

    private final com.observability.ingest.IngestMaskingPolicy contextDisplayMasking =
            new com.observability.ingest.IngestMaskingPolicy();

    private final com.observability.session.SessionFactEventRepository factRepository;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.observability.ingest.SourceCapabilityRegistry sourceCapabilities;

    /** 2026-12-14：Jiuwen 生产者不在会话事实里带 user_id_token，用业务事件的用户身份兜底。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.observability.repository.BusinessEventRepository businessEventRepository;

    public SessionService(SessionRepository sessionRepository,
                          SessionTurnRepository sessionTurnRepository,
                          SpanRepository spanRepository) {
        this(sessionRepository, sessionTurnRepository, spanRepository, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public SessionService(SessionRepository sessionRepository,
                          SessionTurnRepository sessionTurnRepository,
                          SpanRepository spanRepository,
                          com.observability.session.SessionFactEventRepository factRepository) {
        this.sessionRepository = sessionRepository;
        this.sessionTurnRepository = sessionTurnRepository;
        this.spanRepository = spanRepository;
        this.factRepository = factRepository;
    }

    /**
     * 会话列表（分页 + 多条件筛选）
     *
     * @param from      开始时间
     * @param to        结束时间
     * @param intent    意图筛选（按 intentFlow LIKE 匹配）
     * @param agentLevel Agent层级筛选（L0/L1/L2）
     * @param status    状态筛选
     * @param page      页码（0-based）
     * @param size      每页大小
     * @return 分页结果 Map
     */
    public Map<String, Object> listSessions(Instant from, Instant to, String intent,
                                             String agentLevel, String status,
                                             String sessionId, String userId, String channel,
                                             int page, int size,
                                             com.observability.security.SystemQueryScope scope) {
        // 授权集合先解析：越权的显式 systemKey 在这里就抛，不进入查询。
        List<String> readableSystems = scope.readableSystemKeys();
        if (readableSystems.isEmpty()) {
            return Map.of("content", List.of(), "totalElements", 0L,
                    "totalPages", 0, "number", page, "applied_systems", List.of());
        }
        // 0915 静态记录口径对齐：from / to 缺省时不限时间（全量静态分页），仅显式传入时按时间范围过滤。
        if (size <= 0) size = 20;
        if (size > 200) size = 200;
        if (page < 0) page = 0;

        // 捕获为 effectively-final 局部变量，供下方 Specification lambda 使用
        final Instant fromFinal = from;
        final Instant toFinal = to;

        // 归一化筛选入参（去除首尾空白/换行，兼容 trace 携带的 sessionId 末尾 \n）
        String sidFilter = (sessionId != null && !sessionId.isBlank()) ? sessionId.trim() : null;
        String uidFilter = (userId != null && !userId.isBlank()) ? userId.trim() : null;
        String chFilter  = (channel != null && !channel.isBlank()) ? channel.trim() : null;
        String intentFilter = (intent != null && !intent.isBlank()) ? intent.trim() : null;
        String lvlFilter = (agentLevel != null && !agentLevel.isBlank()) ? agentLevel.trim() : null;
        String statusFilter = (status != null && !status.isBlank()) ? status.trim() : null;

        // T-D (T29)：DB 侧分页 + 多条件筛选，避免全量内存加载（大 offset 不再 OOM / 500）。
        // 构造 Specification，将时间范围、等值（sessionId/userId/channel/status）、
        // 模糊（intentFlow LIKE）条件全部下推到数据库。
        Specification<Session> spec = (root, query, cb) -> {
            List<jakarta.persistence.criteria.Predicate> preds = new ArrayList<>();
            preds.add(root.get("systemKey").in(readableSystems));
            // 手机端默认 SID 会跨天复用：列表按最近活动（endTime，缺省 startTime），
            // 不能用首次 startTime，否则今天有 TRACE 的会话会被 7 天窗滤掉。
            jakarta.persistence.criteria.Expression<Instant> lastActivity =
                    cb.coalesce(root.get("endTime"), root.get("startTime"));
            if (fromFinal != null) preds.add(cb.greaterThanOrEqualTo(lastActivity, fromFinal));
            if (toFinal != null) preds.add(cb.lessThanOrEqualTo(lastActivity, toFinal));
            if (sidFilter != null) preds.add(cb.equal(root.get("sessionId"), sidFilter));
            if (uidFilter != null) preds.add(cb.equal(root.get("userId"), uidFilter));
            if (chFilter != null) preds.add(cb.equal(root.get("channel"), chFilter));
            if (statusFilter != null) preds.add(cb.equal(root.get("status"), statusFilter));
            if (intentFilter != null) {
                preds.add(cb.like(cb.upper(root.get("intentFlow")),
                        "%" + intentFilter.toUpperCase().replace("%", "\\%") + "%"));
            }
            if (lvlFilter != null) {
                String needle = lvlFilter.replace("%", "\\%").toUpperCase();
                String family = agentFamily(needle);
                if (family == null) {
                    preds.add(cb.like(cb.upper(root.get("intentFlow")), "%" + needle + "%"));
                } else {
                    preds.add(cb.or(
                            cb.like(cb.upper(root.get("intentFlow")), "%" + needle + "%"),
                            cb.like(cb.upper(root.get("intentFlow")), "%" + family + "%")));
                }
            }
            if (query != null
                    && query.getResultType() != Long.class
                    && query.getResultType() != long.class) {
                query.orderBy(cb.desc(lastActivity), cb.desc(root.get("startTime")));
            }
            return cb.and(preds.toArray(new jakarta.persistence.criteria.Predicate[0]));
        };

        Page<Session> pageResult = sessionRepository.findAll(spec, PageRequest.of(page, size));

        List<Session> pageSlice = pageResult.getContent();
        long totalElements = pageResult.getTotalElements();
        int totalPages = pageResult.getTotalPages();

        // B1-R05：token 按 **复合身份**（systemKey+producer+sessionId）汇总 —— 裸 sessionId 可跨
        // 系统/跨 producer 合法碰撞，按裸 id 汇总会把别的身份的 token 并进行这一行。
        // 性能优化：多条分页时批量拉取本页全部 turns 再按三元组精确分组，消除每页 N+1 查询。
        Map<String, List<SessionTurn>> turnsByIdentity = loadTurnsByIdentityForPage(pageSlice);
        // Batch this page only. Keep the system key in the index even when trace IDs collide.
        var pageSpans = new java.util.HashMap<String,Map<String,List<SpanEntity>>>();
        var traceIds = turnsByIdentity.values().stream().flatMap(List::stream)
                .map(SessionTurn::getTraceId).filter(id -> id != null && !id.isBlank()).distinct().toList();
        var systems = pageSlice.stream().map(Session::getSystemKey).filter(Objects::nonNull).distinct().toList();
        if (!systems.isEmpty()) {
            for (int offset = 0; offset < traceIds.size(); offset += 256) {
                try {
                    var batch = traceIds.subList(offset, Math.min(offset + 256, traceIds.size()));
                    for (var span : spanRepository.findByTraceIdInAndSystemKeyIn(batch, systems)) {
                        pageSpans.computeIfAbsent(span.getSystemKey(), ignored -> new java.util.HashMap<>())
                                .computeIfAbsent(span.getTraceId(), ignored -> new ArrayList<>()).add(span);
                    }
                } catch (Exception unavailable) {
                    log.debug("[Session] Page span batch unavailable");
                }
            }
        }
        List<Map<String, Object>> content = new ArrayList<>(pageSlice.size());
        for (Session s : pageSlice) {
            List<SessionTurn> turns = turnsByIdentity.getOrDefault(
                    sessionIdentityKey(s.getSystemKey(), s.getProducer(), s.getSessionId()), List.of());
            var byId = pageSpans.get(s.getSystemKey());
            List<SpanEntity> selected = byId == null ? List.of() : turns.stream().map(SessionTurn::getTraceId)
                    .distinct().flatMap(id -> byId.getOrDefault(id, List.of()).stream()).toList();
            content.add(toSessionListVO(s, tokensForRead(s, turns), turns, selected));
        }

        return Map.of(
                "content", content,
                "totalElements", totalElements,
                "totalPages", totalPages,
                "number", page,
                "applied_systems", readableSystems
        );
    }

    private Map<String, List<SessionTurn>> loadTurnsByIdentityForPage(List<Session> pageSlice) {
        if (pageSlice.isEmpty()) return Map.of();
        if (pageSlice.size() == 1) {
            Session s = pageSlice.get(0);
            List<SessionTurn> turns = sessionTurnRepository
                    .findBySystemKeyAndProducerAndSessionIdOrderByTurnNumberAsc(
                            s.getSystemKey(), s.getProducer(), s.getSessionId());
            return Map.of(sessionIdentityKey(s.getSystemKey(), s.getProducer(), s.getSessionId()),
                    turns == null ? List.of() : turns);
        }
        Set<String> systemKeys = new LinkedHashSet<>();
        Set<String> sessionIds = new LinkedHashSet<>();
        for (Session s : pageSlice) {
            if (s.getSystemKey() != null) systemKeys.add(s.getSystemKey());
            if (s.getSessionId() != null) sessionIds.add(s.getSessionId());
        }
        if (systemKeys.isEmpty() || sessionIds.isEmpty()) return Map.of();
        List<SessionTurn> batch = sessionTurnRepository
                .findBySystemKeyInAndSessionIdInOrderByTurnNumberAsc(systemKeys, sessionIds);
        if (batch == null || batch.isEmpty()) return Map.of();
        Map<String, List<SessionTurn>> grouped = new HashMap<>();
        for (SessionTurn t : batch) {
            grouped.computeIfAbsent(
                    sessionIdentityKey(t.getSystemKey(), t.getProducer(), t.getSessionId()),
                    k -> new ArrayList<>()).add(t);
        }
        return grouped;
    }

    private static String sessionIdentityKey(String systemKey, String producer, String sessionId) {
        return (systemKey == null ? "" : systemKey) + '\0'
                + (producer == null ? "" : producer) + '\0'
                + (sessionId == null ? "" : sessionId);
    }

    // ── L-3 deep link resolution (§N.7.1): precise triple read or legacy bare-id resolution ──

    /** Resolution outcome for a session read by bare id or by the precise triple. */
    public enum SessionResolutionStatus {
        FOUND, NOT_FOUND, AMBIGUOUS
    }

    /** One authorized candidate for an ambiguous bare session id; never leaks another domain. */
    public record SessionCandidate(String systemKey, String producer, String sessionId,
                                    String displayName, String canonicalUrl) {
    }

    /**
     * Three-state read outcome: FOUND (detail + canonicalUrl inside), NOT_FOUND (same shape for
     * missing and unauthorized, deniedSystemKey only feeds the audit trail), AMBIGUOUS
     * (authorized candidates only, no newest-wins pick).
     */
    public record SessionDetailResolution(SessionResolutionStatus status,
                                          Map<String, Object> detail,
                                          String deniedSystemKey,
                                          java.util.List<SessionCandidate> candidates,
                                          long candidateTotal,
                                          int candidatePage,
                                          int candidateSize) {

        public static SessionDetailResolution found(Map<String, Object> detail) {
            return new SessionDetailResolution(SessionResolutionStatus.FOUND, detail, null, List.of(), 0, 0, 0);
        }

        public static SessionDetailResolution notFound(String deniedSystemKey) {
            return new SessionDetailResolution(SessionResolutionStatus.NOT_FOUND, null, deniedSystemKey, List.of(),
                    0, 0, 0);
        }

        public static SessionDetailResolution ambiguous(java.util.List<SessionCandidate> candidates) {
            java.util.List<SessionCandidate> safe = candidates == null ? List.of() : List.copyOf(candidates);
            int size = safe.isEmpty() ? CANDIDATE_PAGE_SIZE : safe.size();
            return ambiguous(safe, safe.size(), 0, size);
        }

        public static SessionDetailResolution ambiguous(java.util.List<SessionCandidate> candidates,
                                                        long candidateTotal, int candidatePage, int candidateSize) {
            return new SessionDetailResolution(SessionResolutionStatus.AMBIGUOUS, null, null,
                    candidates == null ? List.of() : List.copyOf(candidates),
                    candidateTotal, candidatePage, candidateSize);
        }
    }

    /**
     * Resolve one session for reading: both systemKey and producer given means a precise triple
     * read; both absent means the legacy bare-id resolution (0/1/many authorized hits); exactly
     * one of them is a real 400, no silent producer defaulting (§N.7.1).
     */
    public SessionDetailResolution resolveSessionForRead(String sessionId, String systemKey, String producer,
                                                         com.observability.security.SystemQueryScope scope) {
        return resolveSessionForRead(sessionId, systemKey, producer, scope, 0, CANDIDATE_PAGE_SIZE);
    }

    public SessionDetailResolution resolveSessionForRead(String sessionId, String systemKey, String producer,
                                                         com.observability.security.SystemQueryScope scope,
                                                         int page, int size) {
        String trimmedSystemKey = trimToNull(systemKey);
        String trimmedProducer = trimToNull(producer);
        if ((trimmedSystemKey == null) != (trimmedProducer == null)) {
            throw new IllegalArgumentException(
                    "systemKey and producer must be provided together for a precise session read");
        }
        List<String> readable = scope.readableSystemKeys();

        if (trimmedSystemKey != null) {
            // 精确三元组：授权不足与不存在同形 NOT_FOUND，被拒系统只进审计通道
            if (!readable.contains(trimmedSystemKey)) {
                return SessionDetailResolution.notFound(trimmedSystemKey);
            }
            return sessionRepository
                    .findBySystemKeyAndProducerAndSessionId(trimmedSystemKey, trimmedProducer, sessionId)
                    .map(row -> SessionDetailResolution.found(withCanonical(getSessionDetail(row))))
                    .orElseGet(() -> SessionDetailResolution.notFound(null));
        }

        // 旧兼容裸 id：只查授权系统，再在授权内分页。0/1/多语义不因页码改变。
        if (sessionId == null) {
            return SessionDetailResolution.notFound(null);
        }
        int safePage = Math.max(page, 0);
        int safeSize = size <= 0 ? CANDIDATE_PAGE_SIZE : Math.min(size, CANDIDATE_PAGE_MAX);
        if (readable.isEmpty()) {
            return SessionDetailResolution.notFound(deniedSystemKey(sessionId, readable));
        }
        Page<Session> authorized = sessionRepository.findBySessionIdAndSystemKeyIn(
                sessionId, readable, PageRequest.of(safePage, safeSize, CANDIDATE_SORT));
        long total = authorized.getTotalElements();
        if (total == 0) {
            return SessionDetailResolution.notFound(deniedSystemKey(sessionId, readable));
        }
        if (total == 1) {
            Session row = authorized.getContent().isEmpty()
                    ? sessionRepository.findBySessionIdAndSystemKeyIn(
                            sessionId, readable, PageRequest.of(0, 1, CANDIDATE_SORT)).getContent().get(0)
                    : authorized.getContent().get(0);
            return SessionDetailResolution.found(withCanonical(getSessionDetail(row)));
        }
        List<SessionCandidate> resolvedCandidates = authorized.getContent().stream()
                .map(row -> new SessionCandidate(
                        row.getSystemKey(),
                        orUnknown(row.getProducer()),
                        row.getSessionId(),
                        displayNameOf(row),
                        canonicalSessionUrl(row.getSystemKey(), row.getProducer(), row.getSessionId())))
                .toList();
        return SessionDetailResolution.ambiguous(resolvedCandidates, total, safePage, safeSize);
    }

    /** 授权内没有行时，取一条他域 systemKey 做审计归因。没有行则返回 null，响应侧不带数量。 */
    private String deniedSystemKey(String sessionId, List<String> readable) {
        List<String> keys = readable.isEmpty()
                ? sessionRepository.findSystemKeysBySessionId(sessionId, PageRequest.of(0, 1))
                : sessionRepository.findSystemKeysBySessionIdOutside(sessionId, readable, PageRequest.of(0, 1));
        return keys.isEmpty() ? null : keys.get(0);
    }

    /** Same-origin canonical URL of a session deep link: /obs/session?sessionId=..&systemKey=..&producer=.. */
    public static String canonicalSessionUrl(String systemKey, String producer, String sessionId) {
        return "/obs/session?sessionId=" + urlEncode(sessionId)
                + "&systemKey=" + urlEncode(systemKey)
                + "&producer=" + urlEncode(orUnknown(producer));
    }

    private static Map<String, Object> withCanonical(Map<String, Object> detail) {
        if (detail != null) {
            detail.put("canonicalUrl", canonicalSessionUrl(
                    String.valueOf(detail.get("systemKey")),
                    String.valueOf(detail.get("producer")),
                    String.valueOf(detail.get("sessionId"))));
        }
        return detail;
    }

    private static String displayNameOf(Session row) {
        if (row.getUserId() != null && !row.getUserId().isBlank()) {
            return row.getUserId();
        }
        return row.getSessionId();
    }

    private static String urlEncode(String value) {
        if (value == null) {
            return "";
        }
        return java.net.URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    /** B1-R05：旧行 producer 可能为 NULL —— 读路径统一按 unknown 规范化，不猜归属。 */
    static String orUnknown(String producer) {
        return producer == null || producer.isBlank() ? "unknown" : producer;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /**
     * Detail of one already-authorized session row.  Turns are read by the **composite** identity:
     * a bare {@code sessionId} can legitimately exist in two systems, and reading them by the bare
     * id would either fail the unique-result query or splice another system's turns into this replay.
     */
    Map<String, Object> getSessionDetail(Session session) {
        if (session == null) {
            return null;
        }

        List<SessionTurn> turns = sessionTurnRepository
                .findBySystemKeyAndProducerAndSessionIdOrderByTurnNumberAsc(
                        session.getSystemKey(), session.getProducer(), session.getSessionId());

        Map<String, Object> detail = toSessionDetailVO(session, turns);
        List<com.observability.session.SessionFactEvent> sessionFacts =
                factRepository == null || session.getSystemKey() == null || session.getProducer() == null
                        ? List.of() : factRepository.findBySystemKeyAndProducerAndSessionIdOrderBySequenceNoAsc(
                                session.getSystemKey(), session.getProducer(), session.getSessionId());
        Map<String, String> reasons = new HashMap<>();
        Map<String, com.observability.session.SessionFactEvent> businessFacts = new HashMap<>();
        Map<String, Map<String, SessionRequestAttempt>> attemptsByTurn = new HashMap<>();
        Map<String, com.observability.session.SessionFactEvent> springReceiptFacts = new HashMap<>();
        for (com.observability.session.SessionFactEvent fact : sessionFacts) {
            if (fact.getEventType() != null && Set.of("TURN_COMPLETED", "TURN_FAILED", "TURN_WAITING_USER").contains(fact.getEventType())
                    && fact.getTurnId() != null) {
                if (!SpringTransferSessionReceipt.VERSION.equals(fact.getSchemaVersion())) {
                    businessFacts.putIfAbsent(fact.getTurnId(), fact);
                }
                if (SpringProductSessionReceipt.isSource(fact.getSchemaVersion(), fact.getProducer(), fact.getEventType())
                        || SpringTransferSessionReceipt.isSource(fact)) {
                    springReceiptFacts.putIfAbsent(fact.getTurnId(), fact);
                }
                SessionRequestAttempt attempt = SessionRequestAttempt.from(fact, readProjection(fact.getSafeProjectionJson()));
                if (attempt != null) {
                    attemptsByTurn.computeIfAbsent(fact.getTurnId(), ignored -> new LinkedHashMap<>())
                            .putIfAbsent(attempt.attemptId(), attempt);
                }
            }
            if ("1.1".equals(fact.getSchemaVersion())
                    && "TURN_WAITING_USER".equals(fact.getEventType())
                    && "WAITING_USER".equals(fact.getStatus())
                    && "WAITING_USER".equals(readProjection(fact.getSafeProjectionJson()).get("outcome_reason"))) {
                reasons.put(fact.getTurnId(), "WAITING_USER");
            }
        }

        // Use the accepted composite session identity and batch only its referenced traces.
        Map<String,List<SpanEntity>> byTrace = new java.util.HashMap<>();
        for (SpanEntity span : spansFor(session, turns)) {
            if (session.getSystemKey().equals(span.getSystemKey())) {
                byTrace.computeIfAbsent(span.getTraceId(), ignored -> new ArrayList<>()).add(span);
            }
        }
        byTrace.values().forEach(values -> values.sort(java.util.Comparator.comparing(
                SpanEntity::getStartTime, java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder()))));
        var aux = new AuxModelSummaryService(spanRepository, attributeMapper);
        List<Map<String, Object>> turnVOs = new ArrayList<>();
        for (SessionTurn turn : turns) {
            var trace = byTrace.getOrDefault(turn.getTraceId(), List.of());
            Map<String, Object> view = toTurnVO(turn, trace);
            if (hasMatchingRoot(turn, trace)) {
                var split = ModelTokenSplit.read(trace, attributeMapper);
                if (split != null && turn.getTokens() != null && split.get("total").equals(turn.getTokens().longValue())) {
                    view.put("modelTokenSplit", split);
                }
                var projection = aux.summarizeTrace(trace);
                if (!projection.auxCalls().isEmpty() && projection.summary() != null) {
                    var groups = new LinkedHashMap<String,Object>();
                    projection.summary().groups().forEach((kind, group) -> {
                        if (AuxModelSummaryService.AUX_KINDS.contains(kind) && group.logicalCalls() > 0) {
                            groups.put(kind, group);
                        }
                    });
                    if (!groups.isEmpty()) view.put("auxModelGroups", groups);
                }
            }
            var recordedAttempts = attemptsByTurn.get(turn.getTurnId());
            if (recordedAttempts != null) {
                var attempts = List.copyOf(recordedAttempts.values());
                view.put("attempts", attempts);
                view.put("recordedAttemptTokens", attempts.stream().allMatch(attempt -> attempt.tokens() != null)
                        ? attempts.stream().mapToLong(SessionRequestAttempt::tokens).sum() : null);
            }
            if (reasons.containsKey(turn.getTurnId())) view.put("outcomeReason", reasons.get(turn.getTurnId()));
            var originalFact = businessFacts.get(turn.getTurnId());
            var receiptFact = springReceiptFacts.get(turn.getTurnId());
            if (receiptFact == null || (SpringTransferSessionReceipt.isSource(receiptFact)
                    && (!"completed".equals(turn.getStatus()) || turn.getTraceId() == null
                        || !turn.getTraceId().equals(receiptFact.getTraceId())
                        || !java.util.Objects.equals(turn.getSequenceNo(), receiptFact.getSequenceNo())))) {
                receiptFact = originalFact;
            }
            view.putAll(businessResultView(receiptFact, session.getSystemKey()));
            view.put("presentation", presentationView(businessFacts.get(turn.getTurnId())));
            turnVOs.add(view);
        }
        detail.put("turns", turnVOs);
        detail.put("contextChain", contextChain(sessionFacts));

        return detail;
    }

    /** Read the immutable reliable fact in the already-authorized composite session only. */
    private Map<String,Object> businessResultView(com.observability.session.SessionFactEvent fact, String system) {
        Map<String,String> absent = sourceCapabilities == null ? Map.of("status", "NOT_RECEIVED", "reason", "SAMPLE_NOT_RECEIVED")
                : sourceCapabilities.fieldAbsence(system, "sessions");
        Map<String,Object> view = new LinkedHashMap<>();
        view.put("businessResult", null);
        view.put("businessResultState", absent.get("status"));
        view.put("businessResultReason", absent.get("reason"));
        if (fact == null) return view;
        boolean springTransferReceipt = SpringTransferSessionReceipt.isSource(fact);
        Map<String,Object> projection = readProjection(fact.getSafeProjectionJson(), springTransferReceipt);
        if (!projection.containsKey("business_result_state") && !projection.containsKey("business_result")) return view;
        if (!"1.1".equals(fact.getSchemaVersion()) && !springTransferReceipt
                && !SpringProductSessionReceipt.isSource(fact.getSchemaVersion(), fact.getProducer(), fact.getEventType())) {
            view.put("businessResultState", "WAITING_SOURCE"); view.put("businessResultReason", "UNSUPPORTED_VERSION");
            return view;
        }
        try {
            Map<String,Object> transferBody = springTransferReceipt
                    ? SpringTransferSessionReceipt.validateProjection(projection) : null;
            if (!springTransferReceipt) {
                com.observability.ingest.BusinessResultProjectionValidator.validateEnvelope(projection);
            }
            Object state = projection.get("business_result_state");
            if (state == null) return view;
            view.put("businessResultState", state);
            view.put("businessResultReason", projection.get("business_result_reason"));
            if (projection.get("business_result") != null) {
                Map<String,Object> body = springTransferReceipt ? transferBody
                        : com.observability.ingest.BusinessResultProjectionValidator.validate(projection.get("business_result"));
                Map<String,Object> result = new LinkedHashMap<>(); result.put("schemaVersion", "1");
                result.put("scope", body.get("scope"));
                boolean enhanced = settingsService != null && settingsService.isRedactUserData();
                Object summary = body.get("summary");
                result.put("summary", summary instanceof String text
                        ? contextDisplayMasking.maskContent(text, enhanced) : summary);
                List<Map<String,Object>> operations = new ArrayList<>();
                for (Object item : (List<?>) body.get("operations")) {
                    Map<?,?> raw = (Map<?,?>) item; Map<String,Object> operation = new LinkedHashMap<>();
                    // Values arrive from the ingest-governed safe_projection; re-masking here would
                    // turn governed numbers into masked strings and break numeric reconciliation.
                    for (var field : Map.ofEntries(Map.entry("operation_id", "operationId"), Map.entry("tool_call_id", "toolCallId"),
                            Map.entry("attempt", "attempt"), Map.entry("tool_name", "toolName"), Map.entry("outcome", "outcome"),
                            Map.entry("result_code", "resultCode"), Map.entry("code_source", "codeSource"),
                            Map.entry("confirmation_decision", "confirmationDecision"), Map.entry("confirmation_wait_ms", "confirmationWaitMs"),
                            Map.entry("receipt_kind", "receiptKind"),
                            Map.entry("result_returned_at_utc", "resultReturnedAtUtc")).entrySet()) {
                        if (raw.containsKey(field.getKey())) operation.put(field.getValue(), raw.get(field.getKey()));
                    }
                    if (raw.get("receipt") instanceof Map<?,?> receipt) {
                        Map<String,Object> safe = new LinkedHashMap<>();
                        receipt.forEach((key,value) -> {
                            if (enhanced && value != null && ("amount".equals(key) || "balance".equals(key))) {
                                safe.put((String) key, contextDisplayMasking.maskValue((String) key, value.toString(), true));
                            } else {
                                safe.put((String)key, value);
                            }
                        });
                        operation.put("receipt", safe);
                    }
                    operations.add(operation);
                }
                result.put("operations", operations); view.put("businessResult", result);
            }
        } catch (IllegalArgumentException invalidPersistedObject) {
            view.put("businessResultState", "WAITING_SOURCE");
            view.put("businessResultReason", "UNSUPPORTED_RECEIPT_KIND".equals(invalidPersistedObject.getMessage())
                    ? "UNSUPPORTED_RECEIPT_KIND" : "INVALID_EXTENSION");
            view.put("businessResult", null);
        }
        return view;
    }

    /** Governed presentation passthrough; invalid persisted objects degrade to null, never throw. */
    private Object presentationView(com.observability.session.SessionFactEvent fact) {
        if (fact == null || !"1.1".equals(fact.getSchemaVersion())) return null;
        try {
            Object raw = readProjection(fact.getSafeProjectionJson()).get("presentation");
            return raw == null ? null : com.observability.session.TurnPresentationValidator.validate(raw);
        } catch (IllegalArgumentException invalidPersistedObject) {
            return null;
        }
    }

    private List<Map<String, Object>> contextChain(List<com.observability.session.SessionFactEvent> sessionFacts) {
        List<Map<String, Object>> chain = new ArrayList<>();
        for (com.observability.session.SessionFactEvent fact : sessionFacts) {
            String eventType = fact.getEventType();
            if (!"CONTEXT_COMMITTED".equals(eventType)
                    && !"CONTEXT_COMPACTED".equals(eventType)
                    && !"TRAJECTORY_RECORDED".equals(eventType)
                    && !hasContextReference(fact.getSafeProjectionJson())) {
                continue;
            }
            Map<String, Object> projection = readProjection(fact.getSafeProjectionJson());
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("eventId", contextDisplayValue(fact.getEventId()));
            row.put("eventType", eventType);
            row.put("sequence", fact.getSequenceNo());
            row.put("turnId", contextDisplayValue(fact.getTurnId()));
            row.put("occurredAt", fact.getOccurredAt() == null ? null : fact.getOccurredAt().toString());
            row.put("contextVersion", contextDisplayValue(projection.get("context_version")));
            row.put("causedByEventId", contextDisplayValue(projection.get("caused_by_event_id")));
            row.put("epoch", contextDisplayValue(projection.get("epoch")));
            chain.add(row);
        }
        return chain;
    }

    /** Display-only governance. Never mutate source facts or use masked references as join keys. */
    private Object contextDisplayValue(Object value) {
        if (value instanceof String text) return contextDisplayMasking.maskText(text);
        if (value instanceof Number number) {
            String raw;
            try {
                raw = new java.math.BigDecimal(number.toString()).stripTrailingZeros().toPlainString();
            } catch (NumberFormatException invalidNumber) {
                return null;
            }
            String masked = contextDisplayMasking.maskText(raw);
            return masked.equals(raw) ? number : masked;
        }
        return value instanceof Boolean ? value : null;
    }

    private boolean hasContextReference(String json) {
        Map<String, Object> projection = readProjection(json);
        return projection.get("context_version") != null || projection.get("caused_by_event_id") != null;
    }

    private Map<String, Object> readProjection(String json) {
        return readProjection(json, false);
    }

    private Map<String, Object> readProjection(String json, boolean exactDecimals) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            var reader = attributeMapper.readerFor(new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() { });
            if (exactDecimals) reader = reader.with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
            return reader.readValue(json);
        } catch (Exception exception) {
            return Map.of();
        }
    }

    // ── Upsert (Session Bridge) ──
    // 旧 flat-map upsert 第二投影写路径已按 §N.10.2 删除：POST /api/v1/sessions 现在是
    // LegacySessionBridgeService 的受控兼容入口，唯一写入走 SessionEventIngestService →
    // SessionMaterializer 的可靠事件投影；不再有裸 sessionId 覆盖写、turn 直写或 Redis 副指标直写。

    // ── VO Builders ──

    private record TokenRead(Long value, String source) { }

    private Map<String, Object> toSessionListVO(Session s, TokenRead totalTokens, List<SessionTurn> turns, List<SpanEntity> spans) {
        Map<String, Object> vo = new LinkedHashMap<>();
        String intentFlow = s.getIntentFlow();
        Long durationMs = measuredDuration(s, turns);
        Long tokenVal = totalTokens.value();

        vo.put("sessionId", s.getSessionId());
        vo.put("systemKey", s.getSystemKey());
        vo.put("system_key", s.getSystemKey()); // Additive alias of the same authorized row.
        vo.put("producer", orUnknown(s.getProducer()));
        vo.put("userId", s.getUserId());
        vo.put("channel", s.getChannel());
        vo.put("turnCount", s.getTurnCount());
        vo.put("agentChain", intentFlow);
        vo.put("totalDurationMs", durationMs);
        vo.put("totalTokenInput", null); // Aggregate tokens do not establish an input/output split.
        vo.put("totalTokenOutput", null);
        vo.put("status", s.getStatus());
        vo.put("statusLabel", mapStatusLabel(s.getStatus()));
        // 所有面向前端的 Instant 必须经 BJ_FMT 输出，禁止 toString()（避免 UTC 串比北京慢 8h）
        vo.put("createdAt", s.getStartTime() != null ? BJ_FMT.format(s.getStartTime()) : null);
        vo.put("updatedAt", s.getEndTime() != null ? BJ_FMT.format(s.getEndTime()) : null);

        // Frontend-aligned aliases (SessionTable.jsx expects these names)
        vo.put("rounds", s.getTurnCount());
        vo.put("duration", durationMs);
        vo.put("tokens", tokenVal);
        vo.put("tokenSource", totalTokens.source());
        Instant lastActivity = s.getEndTime() != null ? s.getEndTime() : s.getStartTime();
        vo.put("time", lastActivity != null ? BJ_FMT.format(lastActivity) : null);
        // 意图（取首个，用于筛选/徽标）
        if (intentFlow != null) {
            String[] parts = intentFlow.split("\\s*→\\s*");
            vo.put("intent", parts.length > 0 ? parts[0] : intentFlow);
            vo.put("domainSwitches", countDomainSwitches(parts));
        } else {
            vo.put("intent", null);
            vo.put("domainSwitches", 0);
        }
        // 执行智能体：优先用已记录的 L2 业务名，没有则回看本轮链路，和 Spring 的领域名同一口径。
        vo.put("agents", buildExecutingAgents(turns, spans));
        if (isUnknownUser(s.getUserId())) {
            String recovered = userIdFromSpans(spans);
            if (recovered == null) recovered = userIdFromBusinessEvents(s.getSessionId());
            if (recovered != null) vo.put("userId", recovered);
        }

        return vo;
    }

    /**
     * 构建「执行智能体」列表（用于会话回放列表的「执行智能体」列）：
     * - 每轮对话取该轮最终到达的业务智能体名称：
     *   - 若本轮 intent 为业务领域（WEALTH/TRANSFER/BILL...）→ 即该轮的 L2 业务名
     *   - 否则（CHAT/UNKNOWN 等，未到达 L2）→ 显示 "L1"（代表意图识别/路由异常）
     * - 与 Session.intentFlow（原始意图流）区分：intentFlow 用于意图统计，
     *   本列表用于展示每轮实际执行的智能体，连续相同由前端 dedupAgents 折叠。
     * - B1-R05：turn 按 **复合身份** 取数 —— 裸 sessionId 撞 id 时不得把别的身份的
     *   执行智能体混进这一行。
     */
    private List<SessionTurn> loadTurns(Session session) {
        try {
            return sessionTurnRepository.findBySystemKeyAndProducerAndSessionIdOrderByTurnNumberAsc(
                    session.getSystemKey(), session.getProducer(), session.getSessionId());
        } catch (Exception e) {
            log.debug("[Session] Failed to load turns for sessionId={}: {}", session.getSessionId(), e.getMessage());
            return List.of();
        }
    }

    private List<SpanEntity> spansFor(Session session, List<SessionTurn> turns) {
        List<String> traces = new ArrayList<>();
        for (SessionTurn turn : turns) {
            if (turn.getTraceId() != null && !turn.getTraceId().isBlank() && !traces.contains(turn.getTraceId())) {
                traces.add(turn.getTraceId());
            }
        }
        if (traces.isEmpty() || session.getSystemKey() == null) return List.of();
        try {
            return spanRepository.findByTraceIdInAndSystemKeyIn(traces, List.of(session.getSystemKey()));
        } catch (Exception e) {
            log.debug("[Session] Failed to load spans for sessionId={}: {}", session.getSessionId(), e.getMessage());
            return List.of();
        }
    }

    /**
     * 构建「执行智能体」列表。Spring 写入的是领域名（BILL/WEALTH/TRANSFER）。
     * 九问写入的是 L2:WEALTH_INTERPRET 这类路径；没有路径时再从本轮 span 的 intent/agent.name 取。
     * 未到达业务智能体时仍显示 L1。
     */
    private List<String> buildExecutingAgents(List<SessionTurn> turns, List<SpanEntity> spans) {
        List<String> exec = new ArrayList<>();
        for (SessionTurn turn : turns) {
            String name = lastBusinessAgent(turn.getAgentPath());
            if (name == null) name = businessIntent(turn.getIntent());
            if (name == null) name = businessIntentFromSpans(spans, turn.getTraceId());
            exec.add(name == null ? "L1" : displayAgent(name));
        }
        return exec;
    }

    private static String lastBusinessAgent(String path) {
        if (path == null || path.isBlank()) return null;
        String last = null;
        for (String part : path.split("\\s*(?:→|->)\\s*")) {
            String token = part.trim();
            int marker = token.toUpperCase().indexOf("L2");
            if (marker < 0) continue;
            String name = token.substring(marker + 2).replaceAll("^[:(]+", "").replaceAll("[)]+$", "").trim();
            if (!name.isBlank()) last = name;
        }
        return last;
    }

    private String businessIntent(String intent) {
        return isBusinessDomain(intent) ? intent : null;
    }

    private String businessIntentFromSpans(List<SpanEntity> spans, String traceId) {
        if (traceId == null || traceId.isBlank()) return null;
        String found = null;
        for (SpanEntity span : spans) {
            if (!traceId.equals(span.getTraceId())) continue;
            String intent = spanAttribute(span, "intent");
            if (isBusinessDomain(intent)) found = intent;
            if (found == null) {
                String agent = spanAttribute(span, "agent.name");
                if (isBusinessDomain(agent)) found = agent;
            }
        }
        return found;
    }

    private static String displayAgent(String name) {
        String up = name.toUpperCase(Locale.ROOT);
        if (up.contains("ORCHESTR")) return "ORCHESTRATION";
        if (up.contains("WEALTH")) return "WEALTH";
        if (up.contains("TRANSFER")) return "TRANSFER";
        if (up.contains("BILL")) return "BILL";
        if (up.contains("ACCOUNT")) return "ACCOUNT";
        return up;
    }

    private static boolean isUnknownUser(String userId) {
        return userId == null || userId.isBlank() || "unknown".equalsIgnoreCase(userId);
    }

    private String userIdFromSpans(List<SpanEntity> spans) {
        for (SpanEntity span : spans) {
            for (String key : List.of("user.id", "enduser.id", "user_id")) {
                String value = spanAttribute(span, key);
                if (!isUnknownUser(value)) return value.trim();
            }
        }
        return null;
    }

    private String spanAttribute(SpanEntity span, String key) {
        String raw = span.getAttributes();
        if (raw == null || raw.isBlank()) return null;
        try {
            JsonNode node = attributeMapper.readTree(raw);
            if (node.has(key) && node.get(key).isTextual()) return node.get(key).asText();
            if (node.isArray()) {
                for (JsonNode item : node) {
                    if (key.equals(item.path("key").asText()) && item.path("value").has("stringValue")) {
                        return item.path("value").path("stringValue").asText();
                    }
                }
            }
        } catch (Exception ignored) {
            return null;
        }
        return null;
    }

    private boolean isBusinessDomain(String intent) {
        if (intent == null || intent.isBlank()) return false;
        String up = intent.toUpperCase();
        return !up.equals("CHAT") && !up.equals("UNKNOWN") && !up.equals("UNSUPPORTED")
                && !up.equals("L0") && !up.equals("L1") && !up.equals("L2")
                && !up.equals("DOMAINROUTER") && !up.equals("CONTEXTROUTER")
                && !up.equals("SUBGRAPHROUTER") && !up.equals("CHATSERVICE");
    }

    /** Trace chains collapse WEALTH_* to WEALTH and BILL_* to BILL. */
    private static String agentFamily(String needle) {
        if (needle.startsWith("WEALTH") && needle.length() > "WEALTH".length()) return "WEALTH";
        if (needle.startsWith("BILL") && needle.length() > "BILL".length()) return "BILL";
        if (needle.startsWith("TRANSFER") && needle.length() > "TRANSFER".length()) return "TRANSFER";
        return null;
    }

    private Map<String, Object> toSessionDetailVO(Session s, List<SessionTurn> turns) {
        Map<String, Object> vo = new LinkedHashMap<>();
        String intentFlow = s.getIntentFlow();
        Long durationMs = measuredDuration(s, turns);
        TokenRead tokenRead = tokensForRead(s, turns);
        Long tokenVal = tokenRead.value();

        vo.put("sessionId", s.getSessionId());
        vo.put("systemKey", s.getSystemKey());
        vo.put("system_key", s.getSystemKey()); // Keep list/detail identity aliases consistent.
        vo.put("producer", orUnknown(s.getProducer()));
        vo.put("userId", s.getUserId());
        vo.put("channel", s.getChannel());
        vo.put("turnCount", s.getTurnCount());
        vo.put("agentChain", intentFlow);
        vo.put("totalDurationMs", durationMs);
        vo.put("totalTokenInput", null);
        vo.put("totalTokenOutput", null);
        vo.put("status", s.getStatus());
        vo.put("satisfactionRating", s.getSatisfactionRating());
        vo.put("satisfactionReason", s.getSatisfactionReason());
        vo.put("rerouteTriggered", Boolean.TRUE.equals(s.getRerouteTriggered())); // 待定项 B

        // Frontend-aligned aliases (SessionDetailModal.jsx expects these names)
        vo.put("duration", durationMs);
        vo.put("durationText", formatDuration(durationMs));
        vo.put("timeRange", formatTimeRange(s.getStartTime(), s.getEndTime()));
        vo.put("domainSwitches", countDomainSwitchesFromFlow(intentFlow));
        vo.put("tokens", tokenVal);
        vo.put("tokenSource", tokenRead.source());

        // Summary object for modal footer
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("intentFlow", intentFlow != null ? intentFlow : "-");
        summary.put("domainSwitches", countDomainSwitchesFromFlow(intentFlow));
        summary.put("totalDuration", formatDuration(durationMs));
        summary.put("totalTokens", tokenVal);
        vo.put("summary", summary);
        vo.put("fieldEvidence", fieldEvidence(s.getSystemKey(), vo));

        // 2026-12-14：详情与列表同一口径 —— 投影缺失时优先从链路 Span 回填，再回退业务事件的用户身份（Jiuwen 场景）。
        if (isUnknownUser((String) vo.get("userId"))) {
            String recovered = userIdFromSpans(spansFor(s, turns));
            if (recovered == null) recovered = userIdFromBusinessEvents(s.getSessionId());
            if (recovered != null) vo.put("userId", recovered);
        }

        return vo;
    }

    /**
     * 2026-12-14：会话投影（SessionFactEvent.safeProjection.user_id_token）缺失时的兜底。
     * Jiuwen 生产者的用户身份只随业务事件（mbank_answer_presented/page_view 等）上报，
     * 会话事实里没有，导致列表 User ID 显示 unknown。按会话取最近一条真实用户身份。
     */
    private String userIdFromBusinessEvents(String sessionId) {
        if (businessEventRepository == null || sessionId == null || sessionId.isBlank()) return null;
        try {
            for (String candidate : businessEventRepository.findKnownUserIdsBySessionId(sessionId)) {
                if (!isUnknownUser(candidate)) return candidate.trim();
            }
        } catch (RuntimeException ignored) {
            // 兜底失败不阻断列表/详情。
        }
        return null;
    }

    private Map<String, Object> fieldEvidence(String systemKey) {
        Map<String, String> absence = sourceCapabilities == null
                ? Map.of("status", "NOT_RECEIVED", "reason", "SAMPLE_NOT_RECEIVED")
                : sourceCapabilities.fieldAbsence(systemKey, "sessions");
        return Map.of("tokens", absence, "duration", absence, "ttft", absence,
                "traceId", Map.of("status", "WAITING_SOURCE", "reason", "TRACE_LINK_NOT_PROVIDED"));
    }

    /** Availability describes this authorized projection, not just deployment capabilities. */
    private Map<String, Object> fieldEvidence(String systemKey, Map<String, Object> projection) {
        var evidence = new LinkedHashMap<>(fieldEvidence(systemKey));
        for (String field : List.of("tokens", "duration")) {
            Object value = projection.get(field);
            if (value instanceof Number number && Double.isFinite(number.doubleValue()) && number.doubleValue() >= 0) {
                evidence.put(field, Map.of("status", "AVAILABLE"));
            }
        }
        Object trace = projection.get("traceId");
        if (trace instanceof String id && !id.isBlank() && !"UNKNOWN".equalsIgnoreCase(id)) {
            evidence.put("traceId", Map.of("status", "AVAILABLE"));
        }
        return evidence;
    }

    private boolean hasMatchingRoot(SessionTurn t, List<SpanEntity> trace) {
        if (t.getProducer() == null || t.getSessionId() == null || t.getTurnId() == null) return false;
        SpanEntity root = null;
        for (var span : trace) {
            if (span.getParentSpanId() != null && !span.getParentSpanId().isBlank()) continue;
            if (root != null && !Objects.equals(root.getSpanId(), span.getSpanId())) return false;
            root = span;
        }
        if (root == null) return false;
        try {
            var attrs = attributeMapper.readTree(root.getAttributes());
            return t.getProducer().equals(attrs.path("obs.producer").asText(root.getServiceName()))
                    && t.getSessionId().equals(attrs.path("session.id").asText())
                    && t.getTurnId().equals(attrs.path("turn.id").asText());
        } catch (Exception invalid) {
            return false;
        }
    }

    private Map<String, Object> toTurnVO(SessionTurn t, List<SpanEntity> spans) {
        Map<String, Object> vo = new LinkedHashMap<>();
        // P0-2 整改：从 trace spans 解析真实 model 与 TTFT（替换原硬编码 0L / "qwen-plus"）
        String resolvedModel = null;
        Long resolvedTtft = null;
        Integer resolvedTokens = t.getTokens();
        String resolvedIntent = t.getIntent();
        ProviderFirstOutputTiming.Verified firstOutput = null;
        try {
            if (t.getTraceId() != null && !t.getTraceId().isBlank() && t.getSystemKey() != null) {

                if (spans != null && !spans.isEmpty()) {
                    firstOutput = ProviderFirstOutputTiming.resolve(spans, new ProviderFirstOutputTiming.Identity(
                            t.getSystemKey(),t.getProducer(),t.getSessionId(),t.getTurnId(),t.getTraceId())).orElse(null);
                    if (firstOutput != null) resolvedTtft = firstOutput.requestMs();
                    for (SpanEntity s : spans) {
                        if (t.getSystemKey() != null && !t.getSystemKey().equals(s.getSystemKey())) continue;
                        try {
                            JsonNode attrs = attributeMapper.readTree(s.getAttributes() == null ? "{}" : s.getAttributes());
                            if (AuxModelSummaryService.isAuxModelSpan(attrs)) continue;
                            for (String key : List.of("gen_ai.response.model", "gen_ai.request.model", "model.name", "llm.model")) {
                                JsonNode model = attrs.get(key);
                                if (model != null && model.isTextual() && !model.asText().isBlank()) {
                                    resolvedModel = model.asText();
                                    break;
                                }
                            }
                        } catch (Exception malformed) {
                            log.debug("[SessionService] Unavailable model attributes: {}", s.getSpanId());
                        }
                        if (resolvedModel != null) break;
                    }
                    if (resolvedModel == null && "mbank-demo".equals(t.getSystemKey())) {
                        for (SpanEntity s : spans) {
                            String op = s.getOperationName();
                            if (!"mbank-demo".equals(s.getSystemKey()) || op == null) continue;
                            int llmMarker = op.indexOf("-LLM:");
                            if (llmMarker >= 0 && op.length() > llmMarker + 5) {
                                resolvedModel = op.substring(llmMarker + 5);
                                break;
                            }
                            if (op.startsWith("L0:") && op.length() > 3) {
                                resolvedModel = op.substring(3);
                                break;
                            }
                        }
                    }
                    if (resolvedTokens == null && ("mbank-demo".equals(t.getSystemKey())
                            || "mobile-bank-jiuwen-java".equals(t.getSystemKey()))) {
                        Long fromSpans = sumTokensFromSpanList(spans, t.getSystemKey());
                        if (fromSpans != null && fromSpans >= 0 && fromSpans <= Integer.MAX_VALUE) {
                            resolvedTokens = fromSpans.intValue();
                        }
                    }
                    if (resolvedIntent == null || resolvedIntent.isBlank() || "UNKNOWN".equalsIgnoreCase(resolvedIntent)) {
                        String spanIntent = businessIntentFromSpans(spans, t.getTraceId());
                        if (spanIntent != null) {
                            resolvedIntent = spanIntent;
                        }
                    }
                }
            }
        } catch (Exception e) {
            log.warn("[SessionService] resolve model/ttft failed for trace={}: {}", t.getTraceId(), e.getMessage());
        }
        vo.put("turnNumber", t.getTurnNumber());
        vo.put("turnId", t.getTurnId());
        vo.put("sequence", t.getSequenceNo());
        vo.put("traceId", t.getTraceId());
        vo.put("graphRunId", t.getGraphRunId());
        vo.put("payloadAvailable", Boolean.TRUE.equals(t.getPayloadAvailable()));
        // Frontend SessionDetailModal expects userMessage / aiMessage (NOT userQuery / aiResponse)
        boolean enhanced = settingsService != null && settingsService.isRedactUserData();
        String userMessage = contextDisplayMasking.maskContent(t.getUserMessage(), enhanced);
        String aiMessage = contextDisplayMasking.maskContent(t.getAiResponse(), enhanced);
        vo.put("userMessage", userMessage);
        vo.put("aiMessage", aiMessage);
        vo.put("inputProjection", userMessage);
        vo.put("outputProjection", aiMessage);
        vo.put("intent", resolvedIntent);
        vo.put("agentLevel", extractAgentLevel(t.getAgentPath()));
        vo.put("agentPath", t.getAgentPath());
        vo.put("agentName", t.getAgentPath()); // keep backward compat
        vo.put("duration", t.getDurationMs());
        vo.put("durationMs", t.getDurationMs()); // keep backward compat
        vo.put("tokenInput", null);
        vo.put("tokenOutput", null);
        vo.put("tokens", resolvedTokens);
        vo.put("ttftMs", resolvedTtft); // Exact Trace projection, never a durable-turn backfill.
        if (firstOutput != null) {
            vo.put("modelFirstOutputMs",firstOutput.modelMs());
            vo.put("firstOutputTiming",firstOutput.timing());
            resolvedModel = firstOutput.model();
        }
        vo.put("rerouteTriggered", Boolean.TRUE.equals(t.getRerouteTriggered())); // 待定项 B：读真实字段，不再硬编码 false
        vo.put("businessOutcome", t.getStatus());
        vo.put("outcome", t.getStatus());
        vo.put("status", t.getStatus()); // used by SessionDetailModal for turn status badges
        // Additional fields used by SessionDetailModal
        vo.put("time", t.getTimestamp() != null ? BJ_FMT.format(t.getTimestamp()) : null);
        vo.put("confidence", t.getConfidence());
        vo.put("model", resolvedModel);
        vo.put("params", null);
        var turnEvidence = new LinkedHashMap<>(fieldEvidence(t.getSystemKey(), vo));
        if (firstOutput != null) {
            turnEvidence.put("ttft",firstOutput.evidence());
            turnEvidence.put("modelFirstOutput",Map.of("status","AVAILABLE","source",ProviderFirstOutputTiming.SOURCE,
                    "basis","MODEL_DISPATCH_TO_FIRST_EFFECTIVE_OUTPUT"));
        }
        vo.put("fieldEvidence", turnEvidence);
        return vo;
    }

    private String extractAgentLevel(String agentPath) {
        if (agentPath == null) return "L0";
        if (agentPath.contains("L2")) return "L2";
        if (agentPath.contains("L1")) return "L1";
        return "L0";
    }

    private String mapStatusLabel(String status) {
        if (status == null) return "未知";
        return switch (status) {
            case "completed" -> "正常";
            case "error" -> "异常";
            case "active" -> "进行中";
            case "waiting_user" -> "等待用户补充";
            case "abandoned" -> "已放弃";
            default -> status;
        };
    }

    /**
     * Format time range: "startTime ~ endTime" or just "startTime" if end is null.
     */
    private String formatTimeRange(Instant start, Instant end) {
        if (start == null) return "-";
        if (end == null) return BJ_FMT.format(start);
        return BJ_FMT.format(start) + " ~ " + BJ_FMT.format(end);
    }

    private String formatDuration(Long ms) {
        if (ms == null) return "缺数";
        if (ms == 0) return "0ms";
        if (ms < 0) return "缺数";
        if (ms < 1000) return ms + "ms";
        long s = ms / 1000;
        if (s < 60) return s + "s";
        long m = s / 60;
        long rs = s % 60;
        if (m < 60) return m + "m " + rs + "s";
        long h = m / 60;
        long rm = m % 60;
        return h + "h " + rm + "m " + rs + "s";
    }

    // ==================== Token / Domain Switch helpers ====================

    /**
     * Count domain switches: number of agent transitions in the deduped chain.
     * e.g. A->A->B => 1 switch, A->B->A => 2 switches, A->A => 0 switches
     */
    private int countDomainSwitches(String[] agents) {
        if (agents == null || agents.length <= 1) return 0;
        int switches = 0;
        for (int i = 1; i < agents.length; i++) {
            if (!agents[i].equals(agents[i - 1])) {
                switches++;
            }
        }
        return switches;
    }

    /**
     * Count domain switches from an intentFlow string (e.g. "L0 → L1 → L2").
     */
    private int countDomainSwitchesFromFlow(String intentFlow) {
        if (intentFlow == null || intentFlow.isBlank()) return 0;
        String arrow = "→";
        String[] parts = intentFlow.split("\\s*" + arrow + "\\s*");
        return countDomainSwitches(parts);
    }

    /**
     * Sum token consumption from span attributes for a session.
     * Collects all traceIds from the session's **own composite identity** turns, then sums
     * ai.token.system/context/output from all spans matching those traceIds. B1-R05: never by
     * bare sessionId — a colliding identity's traces must not contribute tokens here.
     */
    private Long sumTokensFromSpans(Session session) {
        try {
            var turns = sessionTurnRepository
                    .findBySystemKeyAndProducerAndSessionIdOrderByTurnNumberAsc(
                            session.getSystemKey(), session.getProducer(), session.getSessionId());
            if (turns == null || turns.isEmpty()) return null;

            List<String> traceIds = new ArrayList<>();
            for (var turn : turns) {
                if (turn.getTraceId() != null && !turn.getTraceId().isBlank() && !traceIds.contains(turn.getTraceId())) {
                    traceIds.add(turn.getTraceId());
                }
            }
            if (traceIds.isEmpty()) return null;

            List<SpanEntity> spans = spanRepository.findByTraceIdInAndSystemKeyIn(traceIds, List.of(session.getSystemKey()));
            return sumTokensFromSpanList(spans, session.getSystemKey());
        } catch (Exception e) {
            log.debug("[SessionService] Failed to sum tokens from spans for session {}: {}",
                    session.getSessionId(), e.getMessage());
            return null;
        }
    }

    private Long sumTokensFromSpanList(List<SpanEntity> spans, String systemKey) {
        if (spans == null || spans.isEmpty()) return null;
        boolean found = false;
        long total = 0;
        for (SpanEntity span : spans) {
            if (!Objects.equals(systemKey, span.getSystemKey())) continue;
            String attrs = span.getAttributes();
            if (attrs == null || attrs.isBlank()) continue;
            if (attrs.contains("gen_ai.usage.input_tokens") || attrs.contains("gen_ai.usage.output_tokens")
                    || attrs.contains("gen_ai.usage.prompt_tokens") || attrs.contains("gen_ai.usage.completion_tokens")) {
                found = true;
                total += extractTokenValue(attrs, "gen_ai.usage.input_tokens");
                if (attrs.contains("gen_ai.usage.output_tokens")) {
                    total += extractTokenValue(attrs, "gen_ai.usage.output_tokens");
                } else {
                    total += extractTokenValue(attrs, "gen_ai.usage.completion_tokens");
                }
                if (!attrs.contains("gen_ai.usage.input_tokens")) {
                    total += extractTokenValue(attrs, "gen_ai.usage.prompt_tokens");
                }
            } else {
                for (String key : List.of("ai.token.input", "ai.token.system", "ai.token.context", "ai.token.output")) {
                    if (attrs.contains(key)) {
                        found = true;
                        total += extractTokenValue(attrs, key);
                    }
                }
            }
        }
        return found ? total : null;
    }

    /**
     * Complete turn projections take precedence, including explicit zero. Partial data remains
     * missing. Only mbank-demo keeps legacy sampled telemetry fallback, labelled as such;
     * an independent session projection is used only when there are no turns.
     */
    private TokenRead tokensForRead(Session session, List<SessionTurn> turns) {
        boolean any = false;
        long known = 0;
        for (SessionTurn turn : turns) {
            if (turn.getTokens() == null) {
                if (any) {
                    return new TokenRead(null, "WAITING_SOURCE");
                }
                continue;
            }
            any = true;
            known += turn.getTokens();
        }
        if (any && turns.stream().allMatch(turn -> turn.getTokens() != null)) {
            return new TokenRead(known, "TURN_PROJECTION");
        }
        if (any) {
            return new TokenRead(null, "WAITING_SOURCE");
        }
        if ("mbank-demo".equals(session.getSystemKey())
                || "mobile-bank-jiuwen-java".equals(session.getSystemKey())) {
            Long fromSpans = sumTokensFromSpans(session);
            if (fromSpans != null) return new TokenRead(fromSpans, "TRACE_TELEMETRY");
        }
        Long stored = session.getTotalTokens();
        return turns.isEmpty() && stored != null
                ? new TokenRead(stored, "SESSION_PROJECTION")
                : new TokenRead(null, "WAITING_SOURCE");
    }

    /** A stored event span is not a complete duration when a declared turn lacks timing. */
    private static Long measuredDuration(Session session, List<SessionTurn> turns) {
        long known = 0;
        if (!turns.isEmpty() || (session.getTurnCount() != null && session.getTurnCount() > 0)) {
            if (session.getTurnCount() == null || session.getTurnCount() != turns.size()) return null;
            for (SessionTurn turn : turns) {
                if (!Objects.equals(session.getSystemKey(), turn.getSystemKey())
                        || !Objects.equals(session.getProducer(), turn.getProducer())
                        || !Objects.equals(session.getSessionId(), turn.getSessionId())
                        || turn.getDurationMs() == null || turn.getDurationMs() < 0) return null;
                try { known = Math.addExact(known, turn.getDurationMs()); }
                catch (ArithmeticException overflow) { return null; }
            }
        }
        Long stored = session.getDurationMs();
        if (stored == null && session.getDurationSeconds() != null && session.getDurationSeconds() > 0) {
            try { stored = Math.multiplyExact(session.getDurationSeconds(), 1000L); }
            catch (ArithmeticException overflow) { return null; }
        }
        // Keep the existing aggregate only when consistent; do not synthesize a sum or max here.
        return stored != null && stored >= 0 && stored >= known ? stored : null;
    }

    /**
     * Extract a numeric attribute value from a JSON-like attributes string.
     */
    private long extractTokenValue(String attrs, String key) {
        if (attrs == null || !attrs.contains(key)) return 0;
        try {
            int idx = attrs.indexOf(key);
            if (idx < 0) return 0;
            int colonIdx = attrs.indexOf(':', idx + key.length());
            if (colonIdx < 0) return 0;
            int start = colonIdx + 1;
            while (start < attrs.length() && (attrs.charAt(start) == ' ' || attrs.charAt(start) == '"')) start++;
            int end = start;
            while (end < attrs.length() && Character.isDigit(attrs.charAt(end))) end++;
            if (end > start) {
                return Long.parseLong(attrs.substring(start, end));
            }
        } catch (Exception e) {
            // ignore
        }
        return 0;
    }
}
