package com.observability.service;

import com.observability.dto.ApiResponse;
import com.observability.model.Session;
import com.observability.model.SessionTurn;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.repository.SpanRepository;
import com.observability.model.SpanEntity;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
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

    private final SessionRepository sessionRepository;
    private final SessionTurnRepository sessionTurnRepository;
    private final SpanRepository spanRepository;

    public SessionService(SessionRepository sessionRepository,
                          SessionTurnRepository sessionTurnRepository,
                          SpanRepository spanRepository) {
        this.sessionRepository = sessionRepository;
        this.sessionTurnRepository = sessionTurnRepository;
        this.spanRepository = spanRepository;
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
        if (from == null) from = Instant.now().minusSeconds(7 * 86400);
        if (to == null) to = Instant.now();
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
                preds.add(cb.like(root.get("intentFlow"),
                        "%" + lvlFilter.replace("%", "\\%") + "%"));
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
        List<Map<String, Object>> content = new ArrayList<>();
        for (Session s : pageSlice) {
            long totalTokens = sessionTurnRepository
                    .findBySystemKeyAndProducerAndSessionIdOrderByTurnNumberAsc(
                            s.getSystemKey(), s.getProducer(), s.getSessionId())
                    .stream()
                    .mapToLong(t -> t.getTokens() != null ? t.getTokens() : 0)
                    .sum();
            if (totalTokens == 0) {
                totalTokens = sumTokensFromSpans(s);
            }
            content.add(toSessionListVO(s, totalTokens));
        }

        return Map.of(
                "content", content,
                "totalElements", totalElements,
                "totalPages", totalPages,
                "number", page,
                "applied_systems", readableSystems
        );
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
                                          java.util.List<SessionCandidate> candidates) {

        public static SessionDetailResolution found(Map<String, Object> detail) {
            return new SessionDetailResolution(SessionResolutionStatus.FOUND, detail, null, List.of());
        }

        public static SessionDetailResolution notFound(String deniedSystemKey) {
            return new SessionDetailResolution(SessionResolutionStatus.NOT_FOUND, null, deniedSystemKey, List.of());
        }

        public static SessionDetailResolution ambiguous(java.util.List<SessionCandidate> candidates) {
            return new SessionDetailResolution(SessionResolutionStatus.AMBIGUOUS, null, null, candidates);
        }
    }

    /**
     * Resolve one session for reading: both systemKey and producer given means a precise triple
     * read; both absent means the legacy bare-id resolution (0/1/many authorized hits); exactly
     * one of them is a real 400, no silent producer defaulting (§N.7.1).
     */
    public SessionDetailResolution resolveSessionForRead(String sessionId, String systemKey, String producer,
                                                         com.observability.security.SystemQueryScope scope) {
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

        // 旧兼容裸 id 解析：0/1/多命中
        List<Session> candidates = sessionId == null
                ? List.of() : sessionRepository.findBySessionIdIn(List.of(sessionId));
        if (candidates.isEmpty()) {
            return SessionDetailResolution.notFound(null);
        }
        List<Session> allowed = candidates.stream()
                .filter(row -> readable.contains(row.getSystemKey()))
                .toList();
        if (allowed.isEmpty()) {
            return SessionDetailResolution.notFound(candidates.get(0).getSystemKey());
        }
        if (allowed.size() == 1) {
            return SessionDetailResolution.found(withCanonical(getSessionDetail(allowed.get(0))));
        }
        List<SessionCandidate> resolvedCandidates = allowed.stream()
                .sorted(java.util.Comparator
                        .comparing(Session::getSystemKey, Comparator.nullsFirst(Comparator.naturalOrder()))
                        .thenComparing(row -> orUnknown(row.getProducer())))
                .map(row -> new SessionCandidate(
                        row.getSystemKey(),
                        orUnknown(row.getProducer()),
                        row.getSessionId(),
                        displayNameOf(row),
                        canonicalSessionUrl(row.getSystemKey(), row.getProducer(), row.getSessionId())))
                .toList();
        return SessionDetailResolution.ambiguous(resolvedCandidates);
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

        Map<String, Object> detail = toSessionDetailVO(session);

        List<Map<String, Object>> turnVOs = new ArrayList<>();
        for (SessionTurn turn : turns) {
            turnVOs.add(toTurnVO(turn));
        }
        detail.put("turns", turnVOs);

        return detail;
    }

    // ── Upsert (Session Bridge) ──
    // 旧 flat-map upsert 第二投影写路径已按 §N.10.2 删除：POST /api/v1/sessions 现在是
    // LegacySessionBridgeService 的受控兼容入口，唯一写入走 SessionEventIngestService →
    // SessionMaterializer 的可靠事件投影；不再有裸 sessionId 覆盖写、turn 直写或 Redis 副指标直写。

    // ── VO Builders ──

    private Map<String, Object> toSessionListVO(Session s, Long totalTokens) {
        Map<String, Object> vo = new LinkedHashMap<>();
        String intentFlow = s.getIntentFlow();
        // 20260828: 毫秒精度优先（毫秒列回退秒×1000），消除单轮会话"0ms"误导
        Long durationMs = s.getDurationMs() != null ? s.getDurationMs()
                : (s.getDurationSeconds() != null ? s.getDurationSeconds() * 1000 : 0);
        Long tokenVal = totalTokens != null ? totalTokens : 0L;

        vo.put("sessionId", s.getSessionId());
        vo.put("systemKey", s.getSystemKey());
        vo.put("producer", orUnknown(s.getProducer()));
        vo.put("userId", s.getUserId());
        vo.put("channel", s.getChannel());
        vo.put("turnCount", s.getTurnCount());
        vo.put("agentChain", intentFlow);
        vo.put("totalDurationMs", durationMs);
        vo.put("totalTokenInput", tokenVal);
        vo.put("totalTokenOutput", 0L);
        vo.put("status", s.getStatus());
        vo.put("statusLabel", mapStatusLabel(s.getStatus()));
        // 所有面向前端的 Instant 必须经 BJ_FMT 输出，禁止 toString()（避免 UTC 串比北京慢 8h）
        vo.put("createdAt", s.getStartTime() != null ? BJ_FMT.format(s.getStartTime()) : null);
        vo.put("updatedAt", s.getEndTime() != null ? BJ_FMT.format(s.getEndTime()) : null);

        // Frontend-aligned aliases (SessionTable.jsx expects these names)
        vo.put("rounds", s.getTurnCount());
        vo.put("duration", durationMs);
        vo.put("tokens", tokenVal);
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
        // 执行智能体：每轮最终 L2 业务名（无 L2 则 L1），连续相同折叠交由前端 dedupAgents
        vo.put("agents", buildExecutingAgents(s));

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
    private List<String> buildExecutingAgents(Session session) {
        List<String> exec = new ArrayList<>();
        try {
            List<SessionTurn> turns = sessionTurnRepository
                    .findBySystemKeyAndProducerAndSessionIdOrderByTurnNumberAsc(
                            session.getSystemKey(), session.getProducer(), session.getSessionId());
            for (var t : turns) {
                String intent = t.getIntent();
                exec.add(isBusinessDomain(intent) ? intent : "L1");
            }
        } catch (Exception e) {
            log.debug("[Session] Failed to build executing agents for sessionId={}: {}",
                    session.getSessionId(), e.getMessage());
        }
        return exec;
    }

    private boolean isBusinessDomain(String intent) {
        if (intent == null || intent.isBlank()) return false;
        String up = intent.toUpperCase();
        return !up.equals("CHAT") && !up.equals("UNKNOWN") && !up.equals("UNSUPPORTED");
    }

    private Map<String, Object> toSessionDetailVO(Session s) {
        Map<String, Object> vo = new LinkedHashMap<>();
        String intentFlow = s.getIntentFlow();
        // 20260828: 毫秒精度优先（毫秒列回退秒×1000）
        Long durationMs = s.getDurationMs() != null ? s.getDurationMs()
                : (s.getDurationSeconds() != null ? s.getDurationSeconds() * 1000 : 0);
        Long tokenVal = s.getTotalTokens() != null ? s.getTotalTokens() : 0;
        if (tokenVal == 0) {
            tokenVal = sessionTurnRepository
                    .findBySystemKeyAndProducerAndSessionIdOrderByTurnNumberAsc(
                            s.getSystemKey(), s.getProducer(), s.getSessionId())
                    .stream()
                    .mapToLong(t -> t.getTokens() != null ? t.getTokens() : 0)
                    .sum();
        }
        if (tokenVal == 0) {
            tokenVal = sumTokensFromSpans(s);
        }

        vo.put("sessionId", s.getSessionId());
        vo.put("systemKey", s.getSystemKey());
        vo.put("producer", orUnknown(s.getProducer()));
        vo.put("userId", s.getUserId());
        vo.put("channel", s.getChannel());
        vo.put("turnCount", s.getTurnCount());
        vo.put("agentChain", intentFlow);
        vo.put("totalDurationMs", durationMs);
        vo.put("totalTokenInput", tokenVal);
        vo.put("totalTokenOutput", 0L);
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

        // Summary object for modal footer
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("intentFlow", intentFlow != null ? intentFlow : "-");
        summary.put("domainSwitches", countDomainSwitchesFromFlow(intentFlow));
        summary.put("totalDuration", formatDuration(durationMs));
        summary.put("totalTokens", tokenVal);
        vo.put("summary", summary);

        return vo;
    }

    private Map<String, Object> toTurnVO(SessionTurn t) {
        Map<String, Object> vo = new LinkedHashMap<>();
        // P0-2 整改：从 trace spans 解析真实 model 与 TTFT（替换原硬编码 0L / "qwen-plus"）
        String resolvedModel = "未知";
        long resolvedTtft = 0L;
        try {
            if (t.getTraceId() != null) {
                List<SpanEntity> spans = spanRepository.findByTraceIdOrderByStartTimeAsc(t.getTraceId());
                if (spans != null && !spans.isEmpty()) {
                    SpanEntity firstSpan = spans.get(0);
                    SpanEntity llmSpan = null;
                    for (SpanEntity s : spans) {
                        String op = s.getOperationName();
                        // P0-2 增强：不限定 qwen，凡 L0: 前缀的 span 即视为真实 LLM 模型调用，
                        // 取首个作为本轮模型名（兼容 gpt-4o / claude / deepseek 等任意供应商）。
                        if (op != null && op.startsWith("L0:")) {
                            resolvedModel = op.length() > 3 ? op.substring(3) : "";
                            llmSpan = s;
                            break;
                        }
                    }
                    if (llmSpan == null) resolvedModel = "规则模式(确定性路由)";
                    if (llmSpan != null && firstSpan.getStartTime() != null && llmSpan.getStartTime() != null) {
                        resolvedTtft = java.time.Duration.between(firstSpan.getStartTime(), llmSpan.getStartTime()).toMillis();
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
        vo.put("userMessage", t.getUserMessage());
        vo.put("aiMessage", t.getAiResponse());
        vo.put("inputProjection", t.getUserMessage());
        vo.put("outputProjection", t.getAiResponse());
        vo.put("intent", t.getIntent());
        vo.put("agentLevel", extractAgentLevel(t.getAgentPath()));
        vo.put("agentPath", t.getAgentPath());
        vo.put("agentName", t.getAgentPath()); // keep backward compat
        vo.put("duration", t.getDurationMs());
        vo.put("durationMs", t.getDurationMs()); // keep backward compat
        vo.put("tokenInput", t.getTokens() != null ? t.getTokens() : 0);
        vo.put("tokenOutput", 0);
        vo.put("tokens", t.getTokens() != null ? t.getTokens() : 0); // alias used by SessionDetailModal
        vo.put("ttftMs", resolvedTtft); // P0-2 整改：真实 TTFT（首 LLM span 起始 - 首 span 起始，毫秒）
        vo.put("rerouteTriggered", Boolean.TRUE.equals(t.getRerouteTriggered())); // 待定项 B：读真实字段，不再硬编码 false
        vo.put("businessOutcome", t.getStatus());
        vo.put("outcome", t.getStatus());
        vo.put("status", t.getStatus()); // used by SessionDetailModal for turn status badges
        // Additional fields used by SessionDetailModal
        vo.put("time", t.getTimestamp() != null ? BJ_FMT.format(t.getTimestamp()) : null);
        vo.put("confidence", t.getConfidence());
        vo.put("model", resolvedModel); // P0-2 整改：从 L0:qwen-* span operationName 解析真实模型
        vo.put("params", null);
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

    private String formatDuration(long ms) {
        if (ms <= 0) return "-";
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
    private long sumTokensFromSpans(Session session) {
        try {
            var turns = sessionTurnRepository
                    .findBySystemKeyAndProducerAndSessionIdOrderByTurnNumberAsc(
                            session.getSystemKey(), session.getProducer(), session.getSessionId());
            if (turns == null || turns.isEmpty()) return 0;

            List<String> traceIds = new ArrayList<>();
            for (var turn : turns) {
                if (turn.getTraceId() != null && !turn.getTraceId().isBlank() && !traceIds.contains(turn.getTraceId())) {
                    traceIds.add(turn.getTraceId());
                }
            }
            if (traceIds.isEmpty()) return 0;

            List<SpanEntity> spans = spanRepository.findByTraceIdIn(traceIds);
            if (spans == null || spans.isEmpty()) return 0;

            long total = 0;
            for (SpanEntity span : spans) {
                String attrs = span.getAttributes();
                if (attrs == null || attrs.isBlank()) continue;
                total += extractTokenValue(attrs, "ai.token.system");
                total += extractTokenValue(attrs, "ai.token.context");
                total += extractTokenValue(attrs, "ai.token.output");
            }
            return total;
        } catch (Exception e) {
            log.debug("[SessionService] Failed to sum tokens from spans for session {}: {}",
                    session.getSessionId(), e.getMessage());
            return 0;
        }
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
