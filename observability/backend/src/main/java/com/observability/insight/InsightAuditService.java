package com.observability.insight;

import com.observability.model.InsightFindingAudit;
import com.observability.repository.InsightFindingAuditRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 洞察命中的人工处置审计服务（设计 39 §6 第 4 步，P3）。
 *
 * 三条不变量：
 *   ① **只追加**：没有 update / delete 出口。留痕被改写就不再是留痕。
 *   ② **幂等**：`eventId` 命中已存在的行即原样返回，不写第二条（前端重试/双击）。
 *   ③ **不臆造命中**：`detectedAt` 缺失时 `handlingSeconds` 为 `null` 而不是 0
 *      —— 「不知道起点」和「零耗时」是两件事（同族纪律：I-43 `Number(null) === 0`）。
 *
 * ★ 时间来源：`Instant.now()`。本服务**刻意不注入 `Clock`**：
 *   `InsightSpringWiringTest` 要求多构造器的容器组件显式 `@Autowired`，
 *   而这里根本不需要「可注入的现在」—— 用例断言的是**不变量**（单调、非负、
 *   `null` 语义），不是某个具体时刻。为了让用例能断言绝对值而引入第二个构造器，
 *   正是 I-26 那个「单测绿但容器起不来」的翻版。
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

    /**
     * 客户端时钟可领先服务端的容忍度。超过它说明两侧时钟明显不一致，
     * 若照收就会算出「处理时长 −3 小时」这种不可能值。
     */
    private static final Duration CLOCK_SKEW_TOLERANCE = Duration.ofMinutes(5);

    private final InsightFindingAuditRepository audits;

    public InsightAuditService(InsightFindingAuditRepository audits) {
        this.audits = audits;
    }

    /** 追加一条留痕；`eventId` 重复时返回既有行（幂等）。 */
    public Map<String, Object> record(InsightAuditRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("处置留痕请求体不能为空");
        }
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
            // ★ 幂等返回：不覆盖、不新增。调用方拿到的是**第一次**那条留痕。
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
                .actor(trimToNull(request.actor()))
                .note(trimToNull(request.note()))
                .occurredAt(occurredAt)
                .build());
        log.info("[InsightAudit] action={} findingId={} metricId={}",
                action, findingId, saved.getMetricId());
        return Map.of("recorded", true, "event", describe(saved));
    }

    /** 单条命中的完整留痕时间线 + 处理时长。 */
    public Map<String, Object> timeline(String findingId) {
        if (trimToNull(findingId) == null) {
            throw new IllegalArgumentException("findingId 不能为空");
        }
        List<InsightFindingAudit> rows = audits.findByFindingIdOrderByOccurredAtAsc(findingId);
        return timelineOf(findingId, rows);
    }

    /** 运维视图：最近若干条操作留痕（新→旧）。 */
    public Map<String, Object> recent() {
        List<InsightFindingAudit> rows = audits.findTop50ByOrderByOccurredAtDesc();
        LinkedHashMap<String, Object> body = new LinkedHashMap<>();
        body.put("eventCount", rows.size());
        body.put("hasAny", !rows.isEmpty());
        body.put("events", rows.stream().map(InsightAuditService::describe).toList());
        return body;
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
