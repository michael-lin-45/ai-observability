package com.observability.service;

import com.observability.model.Session;
import com.observability.model.SessionTurn;
import com.observability.model.AnswerFeedback;
import com.observability.model.AnswerPresented;
import com.observability.repository.AnswerPresentedRepository;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.repository.AnswerFeedbackRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

/**
 * 满意度查询与反馈服务
 */
@Slf4j
@Service
public class SatisfactionService {

    private final SessionRepository sessionRepository;
    private final SessionTurnRepository sessionTurnRepository;
    private final AnswerFeedbackRepository answerFeedbackRepository;
    private final AnswerPresentedRepository answerPresentedRepository;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.observability.ingest.SystemDirectory systemDirectory;

    public SatisfactionService(SessionRepository sessionRepository,
                               SessionTurnRepository sessionTurnRepository) {
        this(sessionRepository, sessionTurnRepository, null, null);
    }

    public SatisfactionService(SessionRepository sessionRepository,
                               SessionTurnRepository sessionTurnRepository,
                               AnswerFeedbackRepository answerFeedbackRepository) {
        this(sessionRepository, sessionTurnRepository, answerFeedbackRepository, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public SatisfactionService(SessionRepository sessionRepository,
                               SessionTurnRepository sessionTurnRepository,
                               AnswerFeedbackRepository answerFeedbackRepository,
                               AnswerPresentedRepository answerPresentedRepository) {
        this.sessionRepository = sessionRepository;
        this.sessionTurnRepository = sessionTurnRepository;
        this.answerFeedbackRepository = answerFeedbackRepository;
        this.answerPresentedRepository = answerPresentedRepository;
    }

    /**
     * 获取满意度聚合数据
     *
     * @param from 开始时间
     * @param to   结束时间
     */
    Map<String, Object> getSatisfaction(Instant from, Instant to) {
        return getSatisfactionInternal(from,to,null);
    }

    public Map<String,Object> getSatisfaction(Instant from,Instant to,com.observability.security.SystemQueryScope scope) {
        if(scope==null || scope.readableSystemKeys().isEmpty()) throw new org.springframework.security.access.AccessDeniedException("NO_SYSTEM_SCOPE");
        return getSatisfactionInternal(from,to,scope);
    }

    private Map<String,Object> getSatisfactionInternal(Instant from,Instant to,com.observability.security.SystemQueryScope scope) {
        if (from == null) from = Instant.now().minusSeconds(604800); // 默认7天
        if (to == null) to = Instant.now();

        List<Session> sessions = scope==null ? sessionRepository.findByTimeRange(from,to,PageRequest.of(0,Integer.MAX_VALUE)).getContent()
                : sessionRepository.findScopedByTimeRange(scope.readableSystemKeys(),from,to);

        // 满意度分布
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
        List<Map<String, Object>> lowScoreSessions = buildLowScoreSessions(sessions);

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
            Instant now = Instant.now();
            AnswerFeedback feedback = answerFeedbackRepository
                    .findByAnswerIdAndUserIdHash(normalizedAnswerId, userIdHash)
                    .orElse(null);
            if (feedback != null) {
                if (feedback.getSessionId() != null
                        && !normalizedSessionId.equals(feedback.getSessionId())) {
                    log.warn("[Satisfaction] Answer feedback session mismatch: answerId={}", normalizedAnswerId);
                    return false;
                }
                feedback.setSessionId(normalizedSessionId);
                feedback.setRating(normalizedRating);
                feedback.setReason(reason);
                feedback.setUpdatedAt(now);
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
            day.put("satisfiedRate",dayTotal>0?Math.round(daySat*1000.0/dayTotal)/10.0:null);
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
                String reason = s.getSatisfactionReason();
                if (reason != null && !reason.isBlank()) {
                    reasonCounts.merge(reason, 1L, Long::sum);
                } else {
                    reasonCounts.merge("未注明", 1L, Long::sum);
                }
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

    private List<Map<String, Object>> buildLowScoreSessions(List<Session> sessions) {
        List<Map<String, Object>> result = new ArrayList<>();
        int count = 0;

        for (Session s : sessions) {
            if ("unsatisfied".equals(s.getSatisfactionRating()) && count < 20) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("sessionId", s.getSessionId());
                item.put("systemKey", s.getSystemKey());
                item.put("producer", s.getProducer());
                item.put("userId", s.getUserId());
                item.put("rating", s.getSatisfactionRating());
                item.put("reason", s.getSatisfactionReason());
                item.put("domain", extractDomain(s));
                item.put("durationSeconds", s.getDurationSeconds());
                item.put("duration", formatDurationSeconds(s.getDurationSeconds()));

                // 获取第一条用户消息作为 query
                List<SessionTurn> turns = sessionTurnRepository != null
                        ? sessionTurnRepository.findBySystemKeyAndProducerAndSessionIdOrderByTurnNumberAsc(
                                s.getSystemKey(), s.getProducer(), s.getSessionId())
                        : List.of();
                String firstQuery = turns.isEmpty() ? "" : turns.get(0).getUserMessage();
                item.put("query", firstQuery != null ? firstQuery : "");

                result.add(item);
                count++;
            }
        }

        return result;
    }

    private static String extractDomain(Session s) {
        if (s == null) return "";
        String intentFlow = s.getIntentFlow();
        if (intentFlow != null && !intentFlow.isBlank()) {
            String first = intentFlow.split("->|→|,")[0].trim();
            if (!first.isEmpty()) return first;
        }
        return s.getSystemKey() != null ? s.getSystemKey() : "";
    }

    private static String formatDurationSeconds(Long durationSeconds) {
        if (durationSeconds == null || durationSeconds < 0) return null;
        long total = durationSeconds;
        long mins = total / 60;
        long secs = total % 60;
        return mins > 0 ? String.format("%dm %ds", mins, secs) : String.format("%ds", secs);
    }
}
