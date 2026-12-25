package com.observability.insight;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.model.InsightFindingAudit;
import com.observability.repository.InsightFindingAuditRepository;
import com.observability.security.CurrentUserPrincipal;
import com.observability.security.SystemScopeService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/**
 * 洞察命中的人工处置审计服务（设计 39 §6 第 4 步，P3；B1-R03 范围收口）。
 *
 * 三条不变量：
 *   ① **只追加**：没有 update / delete 出口。留痕被改写就不再是留痕。
 *   ② **幂等**：`eventId` 命中已存在的行即原样返回，不写第二条（前端重试/双击）。
 *   ③ **不臆造命中**：`detectedAt` 缺失时 `handlingSeconds` 为 `null` 而不是 0
 *      —— 「不知道起点」和「零耗时」是两件事（同族纪律：I-43 `Number(null) === 0`）。
 *
 * B1-R03 追加不变量：
 *   ④ **范围元数据全部服务端计算**：scope_kind / applied_systems_json / scope_fingerprint /
 *      authorization_version 来自解析后的授权与可信快照证据，客户端 body 不参与；
 *      actor 取已认证主体，不从 body 自授。
 *   ⑤ **对象先授权后回读**：幂等 eventId / timeline / recent 都先做对象授权，
 *      他域对象与「不存在」同形 404（eventId）或空结果（timeline/recent），零写零泄。
 *   ⑥ **旧行 UNKNOWN**：scope_kind 为 NULL 的历史行不对普通用户公开，管理员受控留档；
 *      不从客户端或当前全集回填。
 */
@Service
@Slf4j
public class InsightAuditService {

    /** 已处置（会终止处理时长计时）的动作。 */
    private static final Set<String> HANDLED_ACTIONS = Set.of("CONFIRMED", "REJECTED", "RESOLVED");
    /** 全部允许的动作。`NAVIGATED` 是下钻留痕，**不终止**计时。 */
    static final Set<String> ACTIONS = Set.of("CONFIRMED", "REJECTED", "RESOLVED", "NAVIGATED");
    static final String KIND_CURRENT = "CURRENT";
    static final String KIND_REFERENCE = "REFERENCE";

    /** 旧行范围缺失时的归类：不对普通用户公开。 */
    static final String SCOPE_UNKNOWN = "UNKNOWN";

    /**
     * 客户端时钟可领先服务端的容忍度。超过它说明两侧时钟明显不一致，
     * 若照收就会算出「处理时长 −3 小时」这种不可能值。
     */
    private static final Duration CLOCK_SKEW_TOLERANCE = Duration.ofMinutes(5);

    private final InsightFindingAuditRepository audits;
    private final SystemScopeService systemScopeService;
    private final InsightSnapshotCache snapshotCache;
    private final ObjectMapper objectMapper;

    public InsightAuditService(InsightFindingAuditRepository audits,
                               SystemScopeService systemScopeService,
                               InsightSnapshotCache snapshotCache,
                               ObjectMapper objectMapper) {
        this.audits = audits;
        this.systemScopeService = systemScopeService;
        this.snapshotCache = snapshotCache;
        this.objectMapper = objectMapper;
    }

    /**
     * 追加一条留痕；`eventId` 重复时返回既有行（幂等）。
     *
     * <p>零授权 → {@code AccessDeniedException}（HTTP 403 + 安全审计，零写）；
     * 他域幂等 eventId / 他域 snapshotId → {@link InsightObjectNotFoundException}（同形 404，零写）。</p>
     */
    public Map<String, Object> record(InsightAuditRequest request, CurrentUserPrincipal principal) {
        if (request == null) {
            throw new IllegalArgumentException("处置留痕请求体不能为空");
        }
        List<String> authorized = systemScopeService.requireReadableSystems(
                null, com.observability.security.PermissionCodes.OBS_INSIGHT_ACTION, principal);
        InsightScopeContext scope = scopeFromEvidence(request, principal, authorized);

        String findingId = trimToNull(request.findingId());
        if (findingId == null) {
            throw new IllegalArgumentException("findingId 不能为空");
        }
        String action = trimToNull(request.action());
        if (action == null) {
            throw new IllegalArgumentException("action 不能为空");
        }
        action = action.toUpperCase(java.util.Locale.ROOT);
        if (!ACTIONS.contains(action)) {
            throw new IllegalArgumentException("action 必须是 " + ACTIONS + " 之一，收到 " + action);
        }
        String kind = trimToNull(request.findingKind());
        kind = kind == null ? KIND_CURRENT : kind.toUpperCase(java.util.Locale.ROOT);
        if (!KIND_CURRENT.equals(kind) && !KIND_REFERENCE.equals(kind)) {
            throw new IllegalArgumentException("findingKind 必须是 CURRENT 或 REFERENCE，收到 " + kind);
        }

        Instant occurredAt = Instant.now();
        Instant detectedAt = request.detectedAt();
        if (detectedAt != null && detectedAt.isAfter(occurredAt.plus(CLOCK_SKEW_TOLERANCE))) {
            throw new IllegalArgumentException(
                    "detectedAt 晚于服务端时间超过 " + CLOCK_SKEW_TOLERANCE.toMinutes() + " 分钟，无法计算处理时长");
        }

        String eventId = trimToNull(request.eventId());
        eventId = eventId == null ? UUID.randomUUID().toString() : eventId;
        var existing = audits.findByEventId(eventId);
        if (existing.isPresent()) {
            // ★ 幂等返回前先做对象授权：猜他域 eventId 不得返回既有行，也不得另写一条。
            if (!isVisible(existing.get(), principal, authorized)) {
                throw new InsightObjectNotFoundException("event not found");
            }
            return Map.of("recorded", false, "reason", "eventId 已存在，按幂等原样返回", "event",
                    describe(existing.get()));
        }

        InsightFindingAudit saved = audits.save(InsightFindingAudit.builder()
                .eventId(eventId)
                .findingId(findingId)
                .findingKind(kind)
                .metricId(trimToNull(request.metricId()))
                .ruleId(trimToNull(request.ruleId()))
                .snapshotId(trimToNull(request.snapshotId()))
                .detectedAt(detectedAt)
                .action(action)
                .actor(principal == null ? null : principal.getUsername())
                .note(trimToNull(request.note()))
                .occurredAt(occurredAt)
                .scopeKind(scope.scopeKind())
                .appliedSystemsJson(toJson(scope.appliedSystems()))
                .scopeFingerprint(scope.scopeFingerprint())
                .authorizationVersion(scope.authorizationVersion())
                .systemKey(scope.singleSystemKey())
                .build());
        log.info("[InsightAudit] action={} findingId={} metricId={} scopeKind={} appliedSystems={}",
                action, findingId, saved.getMetricId(), saved.getScopeKind(), scope.appliedSystems());
        return Map.of("recorded", true, "event", describe(saved));
    }

    /**
     * 范围元数据的可信来源（B1-R03：持久元数据从可信证据产生）：
     * 请求带 `snapshotId` 且快照仍在缓存时，以**那份快照**的范围为准（用户当时看的就是这个范围），
     * 但必须整体落在当前授权集合内 —— 撤权后旧快照不可再作为审计证据；越权快照同形 404。
     * 快照不在缓存（过期）或未带 snapshotId 时，回退到当前授权集合。
     */
    private InsightScopeContext scopeFromEvidence(
            InsightAuditRequest request,
            CurrentUserPrincipal principal,
            List<String> authorized) {
        String snapshotId = trimToNull(request.snapshotId());
        if (snapshotId != null && snapshotCache != null) {
            var cached = snapshotCache.find(snapshotId);
            if (cached.isPresent()) {
                InsightSnapshot snapshot = cached.get();
                List<String> applied = snapshot.appliedSystems() == null ? List.of() : snapshot.appliedSystems();
                if (!new TreeSet<>(authorized).containsAll(applied)) {
                    // 快照证据越出当前授权：同形 404，零写
                    throw new InsightObjectNotFoundException("snapshot not found");
                }
                return InsightScopeContext.of(applied, snapshot.authorizationVersion());
            }
        }
        String revision = systemScopeService.snapshot(principal).systemScopeRevision();
        return InsightScopeContext.of(authorized, revision);
    }

    /** 单条命中的完整留痕时间线 + 处理时长；他域行被过滤后与「不存在」同形（空时间线）。 */
    public Map<String, Object> timeline(String findingId, CurrentUserPrincipal principal) {
        if (trimToNull(findingId) == null) {
            throw new IllegalArgumentException("findingId 不能为空");
        }
        List<String> authorized = systemScopeService.requireReadableSystems(
                null, com.observability.security.PermissionCodes.OBS_INSIGHT_READ, principal);
        List<InsightFindingAudit> rows = audits.findByFindingIdOrderByOccurredAtAsc(findingId);
        List<InsightFindingAudit> visible = rows.stream()
                .filter(row -> isVisible(row, principal, authorized))
                .toList();
        return timelineOf(findingId, visible);
    }

    /** 运维视图：最近若干条操作留痕（新→旧）；只返回当前授权可见的行。 */
    public Map<String, Object> recent(CurrentUserPrincipal principal) {
        List<String> authorized = systemScopeService.requireReadableSystems(
                null, com.observability.security.PermissionCodes.OBS_INSIGHT_READ, principal);
        List<InsightFindingAudit> rows = audits.findTop50ByOrderByOccurredAtDesc();
        List<InsightFindingAudit> visible = rows.stream()
                .filter(row -> isVisible(row, principal, authorized))
                .toList();
        LinkedHashMap<String, Object> body = new LinkedHashMap<>();
        body.put("eventCount", visible.size());
        body.put("hasAny", !visible.isEmpty());
        body.put("events", visible.stream().map(InsightAuditService::describe).toList());
        return body;
    }

    /**
     * 行可见性：带范围元数据的行须整体落在当前授权集合内（集合审计要求证据涉及的全部系统
     * 均已授权）；旧 UNKNOWN 行（scope_kind 为 NULL）仅对 SUPER_ADMIN 受控留档。
     */
    private boolean isVisible(InsightFindingAudit row, CurrentUserPrincipal principal, List<String> authorized) {
        if (row == null) {
            return false;
        }
        boolean admin = principal != null && principal.getRoleCodes() != null
                && principal.getRoleCodes().contains(SystemScopeService.ADMIN_ROLE);
        if (trimToNull(row.getScopeKind()) == null) {
            return admin;
        }
        List<String> applied = parseSystems(row.getAppliedSystemsJson());
        if (applied == null) {
            // 元数据损坏：fail closed，普通用户不可见
            return admin;
        }
        return new TreeSet<>(authorized).containsAll(applied);
    }

    private List<String> parseSystems(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new com.fasterxml.jackson.core.type.TypeReference<List<String>>() {
            });
        } catch (Exception failure) {
            return null;
        }
    }

    private String toJson(List<String> systems) {
        try {
            return objectMapper.writeValueAsString(
                    systems == null ? List.of() : systems.stream().sorted().toList());
        } catch (Exception impossible) {
            throw new IllegalStateException("Cannot encode applied systems", impossible);
        }
    }

    /**
     * 时间线聚合。
     *
     * ★ `handlingSeconds` 的起点取**最早一条带 `detectedAt` 的留痕**，而不是当前快照的时刻 ——
     *   快照每 5 分钟换 ID，用「现在」当起点会让处理时长随刷新不断变长。
     * ★ 终点取**最早一条已处置动作**；`NAVIGATED` 不算处置，否则「点了一下链接」就等于处理完了。
     */
    static Map<String, Object> timelineOf(String findingId, List<InsightFindingAudit> rows) {
        LinkedHashMap<String, Object> body = new LinkedHashMap<>();
        body.put("findingId", findingId);
        body.put("eventCount", rows.size());
        body.put("hasAny", !rows.isEmpty());

        Instant detectedAt = null;
        Instant lastActionAt = null;
        Instant handledAt = null;
        for (InsightFindingAudit row : rows) {
            Instant occurred = row.getOccurredAt();
            // ★ 三个量都取**极值**而不是「数组里的第一条/最后一条」：
            //   仓储查询虽然已按 `occurredAt` 升序返回，但把语义建立在调用方的排序上，
            //   会让「换一个查询方法」或「换一个调用方」静默改变结果 ——
            //   首版就是这样写的，被「乱序输入」用例当场逮住。
            if (row.getDetectedAt() != null
                    && (detectedAt == null || row.getDetectedAt().isBefore(detectedAt))) {
                detectedAt = row.getDetectedAt();
            }
            if (occurred != null && (lastActionAt == null || occurred.isAfter(lastActionAt))) {
                lastActionAt = occurred;
            }
            if (occurred != null && row.getAction() != null && HANDLED_ACTIONS.contains(row.getAction())
                    && (handledAt == null || occurred.isBefore(handledAt))) {
                handledAt = occurred;
            }
        }

        Long handlingSeconds = null;
        if (detectedAt != null && handledAt != null) {
            long seconds = Duration.between(detectedAt, handledAt).getSeconds();
            // ★ 负值不出现在响应里：那说明命中时刻本身不可信。宁可说「算不出来」。
            handlingSeconds = seconds < 0 ? null : seconds;
        }
        body.put("detectedAt", detectedAt == null ? null : detectedAt.toString());
        body.put("lastActionAt", lastActionAt == null ? null : lastActionAt.toString());
        body.put("handled", handledAt != null);
        body.put("handlingSeconds", handlingSeconds);
        body.put("handlingNote", handlingSeconds == null
                ? (handledAt == null ? "尚无人工处置动作，不计处理时长" : "命中时刻未知，无法计算处理时长")
                : null);
        body.put("events", rows.stream().map(InsightAuditService::describe).toList());
        return body;
    }

    private static Map<String, Object> describe(InsightFindingAudit row) {
        LinkedHashMap<String, Object> event = new LinkedHashMap<>();
        event.put("eventId", row.getEventId());
        event.put("findingId", row.getFindingId());
        event.put("findingKind", row.getFindingKind());
        event.put("metricId", row.getMetricId());
        event.put("ruleId", row.getRuleId());
        event.put("snapshotId", row.getSnapshotId());
        event.put("detectedAt", row.getDetectedAt() == null ? null : row.getDetectedAt().toString());
        event.put("action", row.getAction());
        event.put("actor", row.getActor());
        event.put("note", row.getNote());
        event.put("occurredAt", row.getOccurredAt() == null ? null : row.getOccurredAt().toString());
        // B1-R03：回读带范围元数据；旧行为 UNKNOWN
        event.put("scopeKind", row.getScopeKind() == null ? SCOPE_UNKNOWN : row.getScopeKind());
        event.put("appliedSystems", row.getAppliedSystemsJson());
        event.put("scopeFingerprint", row.getScopeFingerprint());
        event.put("authorizationVersion", row.getAuthorizationVersion());
        event.put("systemKey", row.getSystemKey());
        return event;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
