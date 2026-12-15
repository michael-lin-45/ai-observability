package com.observability.service;

import com.observability.model.Session;
import com.observability.ingest.IngestMaskingPolicy;
import com.observability.model.AnswerFeedback;
import com.observability.model.AnswerPresented;
import com.observability.repository.AnswerPresentedRepository;
import com.observability.repository.SessionRepository;
import com.observability.repository.AnswerFeedbackRepository;
import com.observability.security.SystemQueryScope;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * 满意度查询与反馈服务
 */
@Slf4j
@Service
public class SatisfactionService {

    private static final String REASON_RECORDED = "已记录（内容隐藏）";
    private static final String REASON_UNSPECIFIED = "未注明";

    private final SessionRepository sessionRepository;
    private final AnswerFeedbackRepository answerFeedbackRepository;
    private final AnswerPresentedRepository answerPresentedRepository;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.observability.ingest.SystemDirectory systemDirectory;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private SettingsService settingsService;

    public SatisfactionService(SessionRepository sessionRepository,
                               AnswerFeedbackRepository answerFeedbackRepository,
                               AnswerPresentedRepository answerPresentedRepository) {
        this.sessionRepository = sessionRepository;
        this.answerFeedbackRepository = answerFeedbackRepository;
        this.answerPresentedRepository = answerPresentedRepository;
    }

    /** Visible for unit tests verifying redaction toggle behavior. */
    void setSettingsService(SettingsService settingsService) {
        this.settingsService = settingsService;
    }

    private boolean isRedactUserData() {
        return settingsService != null && settingsService.isRedactUserData();
    }

    /**
     * 获取满意度聚合数据
     *
     * @param from 开始时间
     * @param to   结束时间
     */
    Map<String, Object> getSatisfaction(Instant from, Instant to) {
        return getSatisfactionInternal(from, to, null, false);
    }

    public Map<String, Object> getSatisfaction(Instant from, Instant to, SystemQueryScope scope) {
        return getSatisfaction(from, to, scope, false);
    }

    public Map<String, Object> getSatisfaction(Instant from, Instant to, SystemQueryScope scope, boolean canReplay) {
        if (scope == null || scope.readableSystemKeys().isEmpty()) {
            throw new org.springframework.security.access.AccessDeniedException("NO_SYSTEM_SCOPE");
        }
        return getSatisfactionInternal(from, to, scope, canReplay);
    }

    private Map<String, Object> getSatisfactionInternal(
            Instant from, Instant to, SystemQueryScope scope, boolean canReplay) {
        if (from == null) from = Instant.now().minusSeconds(604800); // 默认7天
        if (to == null) to = Instant.now();

        List<Session> sessions = scope==null ? sessionRepository.findByTimeRange(from,to,PageRequest.of(0,Integer.MAX_VALUE)).getContent()
                : sessionRepository.findScopedByTimeRange(scope.readableSystemKeys(),from,to);

        // 方案 A（2026-12-15）：生产路径统一按手机银行终端用户的回答级点赞/点踩（answer_presented + answer_feedback）聚合；
        // 仅当未注入回答级仓储（如历史单测仅 mock SessionRepository）时回退旧会话级评分路径。
        if (answerPresentedRepository != null && answerFeedbackRepository != null) {
            return buildAnswerLevelSatisfaction(from, to, scope, canReplay, sessions);
        }

        // 满意度分布（仅历史单测回退）
        long satisfied = 0, neutral = 0, unsatisfied = 0, unrated = 0;
        for (Session s : sessions) {
            String rating = s.getSatisfactionRating();
            if ("satisfied".equals(rating)) satisfied++;
            else if ("neutral".equals(rating)) neutral++;
            else if ("unsatisfied".equals(rating)) unsatisfied++;
            else unrated++;
        }

        long rated = satisfied + neutral + unsatisfied;
        double satisfiedRate = rated > 0 ? satisfied * 100.0 / rated : 0.0;

        Map<String, Long> distribution = new LinkedHashMap<>();
        distribution.put("satisfied", satisfied);
        distribution.put("neutral", neutral);
        distribution.put("unsatisfied", unsatisfied);

        // 7天趋势
        List<Map<String, Object>> trend = buildTrend(from, to, sessions);

        // 不满意原因分布
        List<Map<String, Object>> reasons = buildUnsatisfiedReasons(sessions);

        // 低分会话列表
        List<Map<String, Object>> lowScoreSessions = buildLowScoreSessions(sessions, canReplay);

        // ★ 会话级评价的**样本口径**（设计 39 §5.1「会话评分单独标会话评价，显示已评/未评样本」）。
        //   此前 `unrated` 被算出来却从未出口 —— 页面因此拿不到「有多少会话根本没评分」，
        //   只能看到 3 条满意 2 条一般，很容易被读成「整体满意度 60%」。
        //   低覆盖率下外推「整体满意」是设计明令禁止的呈现，故把分母一起给出。
        //   闭合关系：rated + unrated == total，任何一侧缺失都不得在页面被相加。
        Map<String, Object> sessionSamples = new LinkedHashMap<>();
        sessionSamples.put("rated", rated);
        sessionSamples.put("unrated", unrated);
        // ★ 必须显式转 long：`List#size()` 是 int，直接放进去会得到 `Integer`，
        //   与同对象的 `rated`/`unrated`（long）**类型不一致** —— 本对象会在
        //   `Map<String,Object>` 里被逐键消费，混用会让下游 `instanceof Long` / 强转
        //   一类写法随机失败（本仓已因此丢过一版用例）。三个数同一类型是这条契约的一部分。
        sessionSamples.put("total", (long) sessions.size());
        sessionSamples.put("ratedRate", sessions.isEmpty()
                ? null
                : Math.round(rated * 1000.0 / sessions.size()) / 10.0);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("distribution", distribution);
        result.put("sessionSamples", sessionSamples);
        result.put("satisfiedRate", Math.round(satisfiedRate * 10.0) / 10.0);
        if(scope!=null) {
            if(rated==0) result.put("satisfiedRate",null);
            result.put("sourceStatus",sessions.isEmpty()?"NO_DATA":"FRESH");
        }
        result.put("trend", trend);
        result.put("unsatisfiedReasons", reasons);
        result.put("lowScoreSessions", lowScoreSessions);
        return result;
    }

    /**
     * 提交满意度反馈
     *
     * @param sessionId 会话ID
     * @param rating    评分 (satisfied|neutral|unsatisfied)
     * @param reason    反馈原因（可选）
     */
    @Transactional
    public boolean submitSatisfaction(String sessionId, String rating, String reason) {
        if (sessionId == null || sessionId.isBlank()) {
            return false;
        }
        String normalizedSessionId = sessionId.trim();
        try {
            List<Session> owners = sessionRepository.findBySessionIdIn(List.of(normalizedSessionId));
            Session session = null;
            if (owners != null && owners.size() == 1) {
                Session candidate = owners.get(0);
                if (systemDirectory == null || (candidate.getProducer() != null && candidate.getSystemKey() != null
                        && systemDirectory.systemKeyForProducer(candidate.getProducer())
                                .filter(candidate.getSystemKey()::equals).isPresent())) {
                    session = candidate;
                }
            } else if (owners != null && owners.size() > 1) {
                log.warn("[Satisfaction] Ambiguous session across multiple systems: sessionId={}", normalizedSessionId);
                return false;
            }
            if (session == null) {
                session = sessionRepository.findBySystemKeyAndProducerAndSessionId(
                        com.observability.ingest.DemoSystemRegistrar.DEMO_SYSTEM_KEY,
                        com.observability.ingest.DemoSystemRegistrar.TRUSTED_DEMO_PRODUCER, normalizedSessionId).orElse(null);
            }
            if (session == null) {
                log.warn("[Satisfaction] Session not found: {}", normalizedSessionId);
                return false;
            }

            session.setSatisfactionRating(rating);
            session.setSatisfactionReason(reason);
            sessionRepository.save(session);

            log.info("[Satisfaction] Feedback saved: systemKey={}, sessionId={}, rating={}",
                    session.getSystemKey(), normalizedSessionId, rating);
            return true;
        } catch (Exception e) {
            log.error("[Satisfaction] Failed to submit feedback: {}", e.getMessage());
            return false;
        }
    }

    /**
     * Submit answer-level feedback. The answer path never mutates the session
     * satisfaction columns; those columns remain the BUS-015 session contract.
     */
    @Transactional
    public boolean submitSatisfaction(String sessionId, String answerId, String rating, String reason) {
        if (answerId == null || answerId.isBlank()) {
            return submitSatisfaction(sessionId, rating, reason);
        }
        if (answerFeedbackRepository == null) {
            log.warn("[Satisfaction] Answer feedback repository is unavailable");
            return false;
        }
        String normalizedSessionId = sessionId == null ? "" : sessionId.trim();
        String normalizedAnswerId = answerId.trim();
        String normalizedRating = rating == null ? "" : rating.trim().toLowerCase(Locale.ROOT);
        if (normalizedSessionId.isEmpty() || normalizedAnswerId.isEmpty()
                || !List.of("satisfied", "neutral", "unsatisfied").contains(normalizedRating)) {
            return false;
        }
        try {
            List<Session> owners = sessionRepository.findBySessionIdIn(List.of(normalizedSessionId));
            if (owners.size() > 1) return false;
            if (systemDirectory != null) {
                if (!owners.isEmpty()) {
                    Session owner = owners.get(0);
                    if (owner.getProducer() == null || owner.getSystemKey() == null
                            || systemDirectory.systemKeyForProducer(owner.getProducer())
                                    .filter(owner.getSystemKey()::equals).isEmpty()) {
                        return false;
                    }
                } else if (systemDirectory.systemKeyForProducer(
                        com.observability.ingest.DemoSystemRegistrar.TRUSTED_DEMO_PRODUCER).isEmpty()
                        && systemDirectory.systems().isEmpty()) {
                    return false;
                }
            }
            String userIdHash;
            if (answerPresentedRepository != null) {
                List<AnswerPresented> presented = answerPresentedRepository
                        .findBySessionIdAndAnswerIdOrderByPresentationVersionDescPresentedAtDesc(
                                normalizedSessionId, normalizedAnswerId);
                if (presented == null || presented.isEmpty()) {
                    log.warn("[Satisfaction] Answer was not presented: sessionId={}, answerId={}",
                            normalizedSessionId, normalizedAnswerId);
                    return false;
                }
                Set<String> hashes = new HashSet<>();
                for (AnswerPresented item : presented) hashes.add(item.getUserIdHash());
                if (hashes.size() != 1) return false;
                userIdHash = hashes.iterator().next();
                if (userIdHash == null || !userIdHash.matches("[a-fA-F0-9]{64}")) return false;
            } else {
                return false; // absent presentation storage cannot authorize an answer write.
            }
            AnswerFeedback feedback = answerFeedbackRepository
                    .findByAnswerIdAndUserIdHash(normalizedAnswerId, userIdHash)
                    .orElse(null);
            Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
            if (feedback != null) {
                if (feedback.getSessionId() != null
                        && !normalizedSessionId.equals(feedback.getSessionId())) {
                    log.warn("[Satisfaction] Answer feedback session mismatch: answerId={}", normalizedAnswerId);
                    return false;
                }
                feedback.setSessionId(normalizedSessionId);
                if (!normalizedRating.equals(feedback.getRating())) {
                    answerFeedbackRepository.preserveCurrentRating(feedback.getId());
                    Instant previous = feedback.getUpdatedAt();
                    feedback.setUpdatedAt(now.isAfter(previous) ? now
                            : previous.plus(1, ChronoUnit.MICROS));
                    feedback.setRating(normalizedRating);
                }
                feedback.setReason(reason);
            } else {
                feedback = AnswerFeedback.builder()
                        .sessionId(normalizedSessionId)
                        .answerId(normalizedAnswerId)
                        .userIdHash(userIdHash)
                        .rating(normalizedRating)
                        .reason(reason)
                        .createdAt(now)
                        .updatedAt(now)
                        .build();
            }
            answerFeedbackRepository.save(feedback);
            log.info("[Satisfaction] Answer feedback saved: sessionId={}, answerId={}, rating={}",
                    normalizedSessionId, normalizedAnswerId, normalizedRating);
            return true;
        } catch (Exception e) {
            log.error("[Satisfaction] Failed to submit answer feedback: {}", e.getMessage());
            return false;
        }
    }

    // ── Builders ──

    private List<Map<String, Object>> buildTrend(Instant from, Instant to,List<Session> sessions) {
        List<Map<String, Object>> trend = new ArrayList<>();
        // 按天分组计算（统一使用北京时间，使"今日满意度"边界与北京展示一致）
        ZoneId beijing = ZoneId.of("Asia/Shanghai");
        LocalDate startDate = from.atZone(beijing).toLocalDate();
        LocalDate endDate = to.atZone(beijing).toLocalDate();

        for (LocalDate date = startDate; !date.isAfter(endDate); date = date.plusDays(1)) {
            Instant dayStart = date.atStartOfDay(beijing).toInstant();
            Instant dayEnd = date.plusDays(1).atStartOfDay(beijing).toInstant();

            List<Session> daySessions = sessions.stream().filter(s -> s.getStartTime()!=null
                    && !s.getStartTime().isBefore(dayStart) && s.getStartTime().isBefore(dayEnd)).toList();

            long daySat = 0, dayTotal = 0;
            for (Session s : daySessions) {
                String r = s.getSatisfactionRating();
                if (List.of("satisfied","neutral","unsatisfied").contains(r==null?"":r)) {
                    dayTotal++;
                    if ("satisfied".equals(r)) daySat++;
                }
            }

            Map<String,Object> day=new LinkedHashMap<>();
            day.put("date",date.toString());
            day.put("satisfiedRate", dayTotal > 0 ? daySat * 100.0 / dayTotal : null);
            day.put("rated",dayTotal);day.put("unrated",(long)daySessions.size()-dayTotal);
            day.put("total",(long)daySessions.size());day.put("sourceStatus",dayTotal==0?"NO_DATA":"FRESH");
            trend.add(day);
        }

        return trend;
    }

    private List<Map<String, Object>> buildUnsatisfiedReasons(List<Session> sessions) {
        Map<String, Long> reasonCounts = new LinkedHashMap<>();
        long totalUnsatisfied = 0;

        for (Session s : sessions) {
            if ("unsatisfied".equals(s.getSatisfactionRating())) {
                totalUnsatisfied++;
                reasonCounts.merge(displayReason(s.getSatisfactionReason()), 1L, Long::sum);
            }
        }

        List<Map<String, Object>> reasons = new ArrayList<>();
        for (var entry : reasonCounts.entrySet()) {
            long count = entry.getValue();
            double pct = totalUnsatisfied > 0 ? Math.round(count * 1000.0 / totalUnsatisfied) / 10.0 : 0.0;
            reasons.add(Map.of("reason", entry.getKey(), "count", count, "percentage", pct));
        }

        // 如果没有数据，提供默认分类
        if (reasons.isEmpty()) {
            reasons.add(Map.of("reason", "暂无数据", "count", 0L, "percentage", 0.0));
        }

        return reasons;
    }

    private List<Map<String, Object>> buildLowScoreSessions(List<Session> sessions, boolean canReplay) {
        List<Map<String, Object>> result = new ArrayList<>();
        int count = 0;

        for (Session s : sessions) {
            if ("unsatisfied".equals(s.getSatisfactionRating()) && count < 20) {
                Map<String, Object> item = new LinkedHashMap<>();
                if (canReplay && s.getProducer() != null && !s.getProducer().isBlank()) {
                    item.put("sessionId", s.getSessionId());
                    item.put("producer", s.getProducer());
                }
                item.put("systemKey", s.getSystemKey());
                String userId = s.getUserId();
                if (userId != null && !userId.isBlank()) {
                    // Namespace the token so legacy IDs matching the token format are also pseudonymized.
                    item.put("userId", IngestMaskingPolicy.stableUserToken("satisfaction:" + userId));
                }
                item.put("rating", s.getSatisfactionRating());
                item.put("reason", displayReasonOrNull(s.getSatisfactionReason()));
                // Intent flow is not a governed public domain category.
                item.put("domain", s.getSystemKey());
                item.put("durationSeconds", s.getDurationSeconds());
                item.put("duration", formatDurationSeconds(s.getDurationSeconds()));

                result.add(item);
                count++;
            }
        }

        return result;
    }

    private record AnswerSample(String sessionId, String answerId, Instant at, AnswerFeedback feedback) {}

    private Map<String, Object> buildAnswerLevelSatisfaction(
            Instant from, Instant to, SystemQueryScope scope, boolean canReplay, List<Session> sessions) {
        Map<String, Session> sessionById = new LinkedHashMap<>();
        if (sessions != null) {
            for (Session s : sessions) {
                if (s != null && s.getSessionId() != null) {
                    sessionById.putIfAbsent(s.getSessionId(), s);
                }
            }
        }

        List<AnswerPresented> rawPresented = answerPresentedRepository.findAllByPresentedAtBetween(from, to);
        Map<String, AnswerPresented> presentedByAnswerId = new LinkedHashMap<>();
        if (rawPresented != null) {
            for (AnswerPresented ap : rawPresented) {
                if (ap == null || ap.getAnswerId() == null || ap.getSessionId() == null) continue;
                if (!sessionById.containsKey(ap.getSessionId())) continue;
                if (!"COMPLETED".equalsIgnoreCase(ap.getAnswerStatus())) continue;
                presentedByAnswerId.putIfAbsent(ap.getAnswerId(), ap);
            }
        }

        List<AnswerFeedback> rawFeedback = answerFeedbackRepository.findAllByCreatedAtBetween(from, to);
        Map<String, AnswerFeedback> feedbackByAnswerId = new LinkedHashMap<>();
        if (rawFeedback != null) {
            for (AnswerFeedback fb : rawFeedback) {
                if (fb == null || fb.getAnswerId() == null || fb.getSessionId() == null) continue;
                if (!sessionById.containsKey(fb.getSessionId())) continue;
                AnswerFeedback existing = feedbackByAnswerId.get(fb.getAnswerId());
                if (existing == null || (fb.getUpdatedAt() != null
                        && (existing.getUpdatedAt() == null || fb.getUpdatedAt().isAfter(existing.getUpdatedAt())))) {
                    feedbackByAnswerId.put(fb.getAnswerId(), fb);
                }
            }
        }

        List<AnswerSample> samplesList = new ArrayList<>();
        for (Map.Entry<String, AnswerPresented> entry : presentedByAnswerId.entrySet()) {
            AnswerPresented ap = entry.getValue();
            samplesList.add(new AnswerSample(ap.getSessionId(), entry.getKey(), ap.getPresentedAt(),
                    feedbackByAnswerId.get(entry.getKey())));
        }
        for (Map.Entry<String, AnswerFeedback> entry : feedbackByAnswerId.entrySet()) {
            if (!presentedByAnswerId.containsKey(entry.getKey())) {
                AnswerFeedback fb = entry.getValue();
                samplesList.add(new AnswerSample(fb.getSessionId(), entry.getKey(),
                        fb.getCreatedAt() != null ? fb.getCreatedAt() : fb.getUpdatedAt(), fb));
            }
        }

        long satisfied = 0, unsatisfied = 0, unrated = 0;
        for (AnswerSample sample : samplesList) {
            String rating = sample.feedback() == null ? null : sample.feedback().getRating();
            if ("satisfied".equalsIgnoreCase(rating)) satisfied++;
            else if ("unsatisfied".equalsIgnoreCase(rating)) unsatisfied++;
            else unrated++;
        }

        long rated = satisfied + unsatisfied;
        long total = samplesList.size();
        double satisfiedRate = rated > 0 ? satisfied * 100.0 / rated : 0.0;

        Map<String, Long> distribution = new LinkedHashMap<>();
        distribution.put("satisfied", satisfied);
        distribution.put("neutral", 0L);
        distribution.put("unsatisfied", unsatisfied);

        Map<String, Object> sessionSamples = new LinkedHashMap<>();
        sessionSamples.put("rated", rated);
        sessionSamples.put("unrated", unrated);
        sessionSamples.put("total", total);
        sessionSamples.put("ratedRate", total == 0 ? null : Math.round(rated * 1000.0 / total) / 10.0);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("granularity", "answer");
        result.put("distribution", distribution);
        result.put("sessionSamples", sessionSamples);
        result.put("satisfiedRate", Math.round(satisfiedRate * 10.0) / 10.0);
        if (scope != null) {
            if (rated == 0) result.put("satisfiedRate", null);
            result.put("sourceStatus", total == 0 ? "NO_DATA" : "FRESH");
        }
        result.put("trend", buildAnswerTrend(from, to, samplesList));
        result.put("unsatisfiedReasons", buildAnswerUnsatisfiedReasons(feedbackByAnswerId.values()));
        result.put("lowScoreSessions", buildAnswerLowScoreSessions(feedbackByAnswerId.values(), sessionById, canReplay));
        return result;
    }

    private List<Map<String, Object>> buildAnswerTrend(Instant from, Instant to, List<AnswerSample> samples) {
        List<Map<String, Object>> trend = new ArrayList<>();
        ZoneId beijing = ZoneId.of("Asia/Shanghai");
        LocalDate startDate = from.atZone(beijing).toLocalDate();
        LocalDate endDate = to.atZone(beijing).toLocalDate();

        for (LocalDate date = startDate; !date.isAfter(endDate); date = date.plusDays(1)) {
            Instant dayStart = date.atStartOfDay(beijing).toInstant();
            Instant dayEnd = date.plusDays(1).atStartOfDay(beijing).toInstant();

            long dayTotal = 0, dayRated = 0, daySat = 0;
            for (AnswerSample sample : samples) {
                Instant at = sample.at();
                if (at != null && !at.isBefore(dayStart) && at.isBefore(dayEnd)) {
                    dayTotal++;
                    String r = sample.feedback() == null ? null : sample.feedback().getRating();
                    if ("satisfied".equalsIgnoreCase(r) || "unsatisfied".equalsIgnoreCase(r)) {
                        dayRated++;
                        if ("satisfied".equalsIgnoreCase(r)) daySat++;
                    }
                }
            }

            Map<String, Object> day = new LinkedHashMap<>();
            day.put("date", date.toString());
            day.put("satisfiedRate", dayRated > 0 ? daySat * 100.0 / dayRated : null);
            day.put("rated", dayRated);
            day.put("unrated", dayTotal - dayRated);
            day.put("total", dayTotal);
            day.put("sourceStatus", dayRated == 0 ? "NO_DATA" : "FRESH");
            trend.add(day);
        }
        return trend;
    }

    private List<Map<String, Object>> buildAnswerUnsatisfiedReasons(Collection<AnswerFeedback> feedbacks) {
        Map<String, Long> reasonCounts = new LinkedHashMap<>();
        long totalUnsatisfied = 0;

        for (AnswerFeedback fb : feedbacks) {
            if ("unsatisfied".equalsIgnoreCase(fb.getRating())) {
                totalUnsatisfied++;
                reasonCounts.merge(displayReason(fb.getReason()), 1L, Long::sum);
            }
        }

        List<Map<String, Object>> reasons = new ArrayList<>();
        for (var entry : reasonCounts.entrySet()) {
            long count = entry.getValue();
            double pct = totalUnsatisfied > 0 ? Math.round(count * 1000.0 / totalUnsatisfied) / 10.0 : 0.0;
            reasons.add(Map.of("reason", entry.getKey(), "count", count, "percentage", pct));
        }

        if (reasons.isEmpty()) {
            reasons.add(Map.of("reason", "暂无数据", "count", 0L, "percentage", 0.0));
        }
        return reasons;
    }

    private List<Map<String, Object>> buildAnswerLowScoreSessions(
            Collection<AnswerFeedback> feedbacks, Map<String, Session> sessionById, boolean canReplay) {
        List<Map<String, Object>> result = new ArrayList<>();
        Set<String> seenSessions = new LinkedHashSet<>();

        for (AnswerFeedback fb : feedbacks) {
            if (!"unsatisfied".equalsIgnoreCase(fb.getRating())) continue;
            if (!seenSessions.add(fb.getSessionId())) continue;
            Session s = sessionById.get(fb.getSessionId());
            if (s == null) continue;

            Map<String, Object> item = new LinkedHashMap<>();
            if (canReplay && s.getProducer() != null && !s.getProducer().isBlank()) {
                item.put("sessionId", s.getSessionId());
                item.put("producer", s.getProducer());
            }
            item.put("systemKey", s.getSystemKey());
            String userId = s.getUserId();
            if (userId != null && !userId.isBlank()) {
                item.put("userId", IngestMaskingPolicy.stableUserToken("satisfaction:" + userId));
            }
            item.put("rating", "unsatisfied");
            item.put("reason", displayReasonOrNull(fb.getReason()));
            item.put("domain", s.getSystemKey());
            item.put("durationSeconds", s.getDurationSeconds());
            item.put("duration", formatDurationSeconds(s.getDurationSeconds()));
            result.add(item);
            if (result.size() >= 20) break;
        }
        return result;
    }

    private String displayReason(String raw) {
        if (raw == null || raw.isBlank()) {
            return REASON_UNSPECIFIED;
        }
        return isRedactUserData() ? REASON_RECORDED : raw.trim();
    }

    private String displayReasonOrNull(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return isRedactUserData() ? REASON_RECORDED : raw.trim();
    }

    private static boolean hasRecordedReason(Session session) {
        return session.getSatisfactionReason() != null && !session.getSatisfactionReason().isBlank();
    }

    private static String formatDurationSeconds(Long durationSeconds) {
        if (durationSeconds == null || durationSeconds < 0) return null;
        long total = durationSeconds;
        long mins = total / 60;
        long secs = total % 60;
        return mins > 0 ? String.format("%dm %ds", mins, secs) : String.format("%ds", secs);
    }
}
