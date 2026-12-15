package com.observability.service;

import com.observability.model.Session;
import com.observability.repository.SessionRepository;
import com.observability.security.SystemQueryScope;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * 会话级评价的**样本口径**（设计 39 §5.1，P2-6）。
 *
 * <p>设计要求：「会话评分单独标会话评价，显示已评/未评样本；低覆盖率时不外推整体满意；
 * 反馈 0 与无评分分开」。</p>
 *
 * <p>原实现把 `unrated` 算出来之后**直接丢弃**（`SatisfactionService` 的循环里有
 * `else unrated++`，但响应里没有这个键）⇒ 前端只能看到 3 条满意 / 2 条一般，
 * 拿不到「还有多少会话根本没评分」，于是「满意率 60%」会在只有 5 个样本时被当成
 * 整体满意度。本用例钉住这个出口：会话级样本必须有分母。</p>
 */
@ExtendWith(MockitoExtension.class)
class SatisfactionServiceSessionSampleTest {

    @Mock
    private SessionRepository sessionRepository;

    @InjectMocks
    private SatisfactionService service;

    private static Session session(String rating) {
        Session s = Session.builder().sessionId("s-" + rating).userId("u-1").build();
        s.setSatisfactionRating(rating);
        return s;
    }

    @Test
    void sessionSamplesExposeRatedAndUnratedWithClosedRelation() {
        List<Session> sessions = new ArrayList<>();
        sessions.add(session("satisfied"));
        sessions.add(session("satisfied"));
        sessions.add(session("satisfied"));
        sessions.add(session("neutral"));
        sessions.add(session("neutral"));
        // ★ 关键：17 个会话未评分。原实现把这个数字丢掉 ⇒ 页面会外推「60% 整体满意」。
        for (int i = 0; i < 17; i++) {
            sessions.add(session(null));
        }

        when(sessionRepository.findByTimeRange(any(), any(), any()))
                .thenReturn(new PageImpl<>(sessions));

        Map<String, Object> result = service.getSatisfaction(
                Instant.parse("2026-09-10T00:00:00Z"), Instant.parse("2026-09-17T00:00:00Z"));

        Object raw = result.get("sessionSamples");
        assertThat(raw)
                .as("响应必须给出会话级样本口径（rated/unrated/total），否则页面无法区分「低覆盖率」与「高覆盖率」")
                .isInstanceOf(Map.class);

        @SuppressWarnings("unchecked")
        Map<String, Object> samples = (Map<String, Object>) raw;
        assertThat(samples.get("rated")).isEqualTo(5L);
        assertThat(samples.get("unrated")).isEqualTo(17L);
        assertThat(samples.get("total")).isEqualTo(22L);
        // 已评占比 = 5/22 ≈ 22.7%：这才是「这份满意率的样本覆盖率」。
        assertThat(samples.get("ratedRate")).isEqualTo(22.7);

        // 闭合关系：rated + unrated == total。任一侧缺失都不得在页面被当成 0 相加。
        long rated = ((Number) samples.get("rated")).longValue();
        long unrated = ((Number) samples.get("unrated")).longValue();
        long total = ((Number) samples.get("total")).longValue();
        assertThat(rated + unrated).isEqualTo(total);

        // 分布与 rated 一致（同一分母），且 satisfiedRate 只在已评样本内计算 ——
        // 这正是「低覆盖率不得外推整体满意」的那条边界。
        @SuppressWarnings("unchecked")
        Map<String, Long> distribution = (Map<String, Long>) result.get("distribution");
        long distributionSum = distribution.values().stream().mapToLong(Long::longValue).sum();
        assertThat(distributionSum).isEqualTo(rated);
        assertThat(result.get("satisfiedRate")).isEqualTo(60.0);
    }

    @Test
    void emptyWindowDoesNotClaimZeroPercentRated() {
        // 空窗：total=0 时「已评占比」是**不可计算**，不是 0%。
        // 给 null 让消费方走「没拿到数」分支；给 0.0 会被画成「0% 覆盖」这个假事实。
        when(sessionRepository.findByTimeRange(any(), any(), any()))
                .thenReturn(new PageImpl<>(List.of()));

        Map<String, Object> result = service.getSatisfaction(
                Instant.parse("2026-09-10T00:00:00Z"), Instant.parse("2026-09-17T00:00:00Z"));

        @SuppressWarnings("unchecked")
        Map<String, Object> samples = (Map<String, Object>) result.get("sessionSamples");
        assertThat(samples.get("total")).isEqualTo(0L);
        assertThat(samples.get("rated")).isEqualTo(0L);
        assertThat(samples.get("ratedRate")).isNull();
    }

    @Test
    void dailyTrendKeepsSmallPositiveRatesSeparateFromZeroAndMissingRatings() {
        String system = "mbank-demo";
        Instant from = Instant.parse("2026-09-10T00:00:00Z");
        var sessions = new ArrayList<Session>();
        for (int index = 0; index < 2500; index++) {
            sessions.add(Session.builder().sessionId("trend-" + index).systemKey(system)
                    .startTime(from).satisfactionRating(index == 0 ? "satisfied" : "neutral").build());
        }
        sessions.add(Session.builder().sessionId("trend-zero").systemKey(system)
                .startTime(from.plusSeconds(86400)).satisfactionRating("neutral").build());
        when(sessionRepository.findScopedByTimeRange(any(), any(), any())).thenReturn(sessions);

        var result = service.getSatisfaction(from, from.plusSeconds(172800),
                new SystemQueryScope(system, Set.of(system)));

        var days = rows(result, "trend");
        assertThat(days.get(0)).containsEntry("satisfiedRate", 0.04).containsEntry("rated", 2500L);
        assertThat(days.get(1)).containsEntry("satisfiedRate", 0.0).containsEntry("rated", 1L);
        assertThat(days.get(2)).containsEntry("satisfiedRate", null).containsEntry("rated", 0L);
    }

    @Test
    void scopedLowScoresGroupReasonsAndExposeReplayIdentityOnlyWithPermission() {
        String system = "mbank-demo";
        Session scored = Session.builder().sessionId("synthetic-low").systemKey(system)
                .producer("mobile-ai-bank-agent").userId("1234567890abcdef1234567890abcdef")
                .intentFlow("synthetic private reason category").build();
        scored.setSatisfactionRating("unsatisfied");
        scored.setSatisfactionReason("synthetic private reason");
        Session noReason = Session.builder().sessionId("synthetic-unclassified").systemKey(system).build();
        noReason.setSatisfactionRating("unsatisfied");
        when(sessionRepository.findScopedByTimeRange(any(), any(), any())).thenReturn(List.of(scored, noReason));

        var scope = new SystemQueryScope(system, Set.of(system));
        var from = Instant.parse("2026-09-10T00:00:00Z");
        var to = from.plusSeconds(3600);
        // 默认 redactUserData=false：直接展示真实原因文本，空原因显示「未注明」
        var insight = service.getSatisfaction(from, to, scope);
        var authorized = service.getSatisfaction(from, to, scope, true);

        for (Map<String, Object> view : List.of(insight, authorized)) {
            assertThat(rows(view, "unsatisfiedReasons")).containsExactlyInAnyOrder(
                    Map.of("reason", "synthetic private reason", "count", 1L, "percentage", 50.0),
                    Map.of("reason", "未注明", "count", 1L, "percentage", 50.0));
            assertThat(rows(view, "lowScoreSessions").get(0)).doesNotContainKey("query")
                    .containsEntry("domain", system).containsEntry("reason", "synthetic private reason");
            assertThat(rows(view, "lowScoreSessions").get(0).get("userId")).isNotEqualTo(scored.getUserId());
        }
        assertThat(rows(insight, "lowScoreSessions")).allSatisfy(row -> assertThat(row).doesNotContainKeys("sessionId", "producer"));
        assertThat(rows(authorized, "lowScoreSessions").get(0)).containsEntry("sessionId", "synthetic-low")
                .containsEntry("systemKey", system).containsEntry("producer", "mobile-ai-bank-agent");
        assertThat(rows(authorized, "lowScoreSessions").get(1)).doesNotContainKeys("sessionId", "producer");
        assertThat(insight.get("sessionSamples")).isEqualTo(authorized.get("sessionSamples"));

        // 开启数据脱敏（redactUserData=true）：折叠为「已记录（内容隐藏）」
        SettingsService redacting = org.mockito.Mockito.mock(SettingsService.class);
        when(redacting.isRedactUserData()).thenReturn(true);
        service.setSettingsService(redacting);
        var redacted = service.getSatisfaction(from, to, scope, true);
        assertThat(rows(redacted, "unsatisfiedReasons")).containsExactlyInAnyOrder(
                Map.of("reason", "已记录（内容隐藏）", "count", 1L, "percentage", 50.0),
                Map.of("reason", "未注明", "count", 1L, "percentage", 50.0));
        assertThat(rows(redacted, "lowScoreSessions").get(0)).containsEntry("reason", "已记录（内容隐藏）");
    }

    @Test
    void answerLevelAggregationCountsThumbsUpAndDownWithRedactionToggle() {
        String system = "mbank-demo";
        Instant from = Instant.parse("2026-12-14T00:00:00Z");
        Instant to = from.plusSeconds(3600);
        Session s1 = Session.builder().sessionId("s-1").systemKey(system)
                .producer("mobile-ai-bank-agent").userId("u-real-1").startTime(from).build();

        var presentedRepo = org.mockito.Mockito.mock(com.observability.repository.AnswerPresentedRepository.class);
        var feedbackRepo = org.mockito.Mockito.mock(com.observability.repository.AnswerFeedbackRepository.class);
        when(sessionRepository.findScopedByTimeRange(any(), any(), any())).thenReturn(List.of(s1));
        when(presentedRepo.findAllByPresentedAtBetween(any(), any())).thenReturn(List.of(
                com.observability.model.AnswerPresented.builder().sessionId("s-1").answerId("a-1")
                        .answerStatus("COMPLETED").presentedAt(from.plusSeconds(10)).build(),
                com.observability.model.AnswerPresented.builder().sessionId("s-1").answerId("a-2")
                        .answerStatus("COMPLETED").presentedAt(from.plusSeconds(20)).build(),
                com.observability.model.AnswerPresented.builder().sessionId("s-1").answerId("a-3")
                        .answerStatus("COMPLETED").presentedAt(from.plusSeconds(30)).build()
        ));
        when(feedbackRepo.findAllByCreatedAtBetween(any(), any())).thenReturn(List.of(
                com.observability.model.AnswerFeedback.builder().sessionId("s-1").answerId("a-1")
                        .rating("satisfied").createdAt(from.plusSeconds(15)).updatedAt(from.plusSeconds(15)).build(),
                com.observability.model.AnswerFeedback.builder().sessionId("s-1").answerId("a-2")
                        .rating("unsatisfied").reason("回答不准确").createdAt(from.plusSeconds(25)).updatedAt(from.plusSeconds(25)).build()
        ));

        SatisfactionService answerService = new SatisfactionService(sessionRepository, feedbackRepo, presentedRepo);
        var scope = new SystemQueryScope(system, Set.of(system));
        var view = answerService.getSatisfaction(from, to, scope, true);

        assertThat(view.get("granularity")).isEqualTo("answer");
        @SuppressWarnings("unchecked")
        Map<String, Object> samples = (Map<String, Object>) view.get("sessionSamples");
        assertThat(samples).containsEntry("rated", 2L).containsEntry("unrated", 1L).containsEntry("total", 3L);
        assertThat(view.get("satisfiedRate")).isEqualTo(50.0);
        assertThat(rows(view, "unsatisfiedReasons")).containsExactly(
                Map.of("reason", "回答不准确", "count", 1L, "percentage", 100.0));
        assertThat(rows(view, "lowScoreSessions")).hasSize(1);
        assertThat(rows(view, "lowScoreSessions").get(0))
                .containsEntry("sessionId", "s-1").containsEntry("reason", "回答不准确");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows(Map<String, Object> result, String key) {
        return (List<Map<String, Object>>) result.get(key);
    }
}
