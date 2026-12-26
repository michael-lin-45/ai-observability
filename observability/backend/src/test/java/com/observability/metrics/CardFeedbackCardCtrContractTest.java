package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.BusinessEventIngestRequest;
import com.observability.model.AnswerFeedback;
import com.observability.model.AnswerPresented;
import com.observability.model.BusinessEvent;
import com.observability.model.Session;
import com.observability.repository.AnswerFeedbackRepository;
import com.observability.repository.AnswerPresentedRepository;
import com.observability.repository.BusinessEventRepository;
import com.observability.repository.MetricFactRepository;
import com.observability.repository.SessionRepository;
import com.observability.service.BusinessEventMetricProjector;
import com.observability.service.BusinessEventService;
import com.observability.service.SatisfactionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * End-to-end contract tests for Package F (QLT-021/022/023/031 answer feedback)
 * and Package C (BUS-017 result card CTR) against real JPA services and funnel queries.
 */
@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF"
})
class CardFeedbackCardCtrContractTest {

    private static final String SYS_A = "sys-alpha";
    private static final String PROD_A = "prod-alpha";
    private static final String SYS_B = "sys-beta";
    private static final String PROD_B = "prod-beta";
    private static final String USER = "demo_user_01";

    @Autowired
    private BusinessEventRepository businessEventRepository;
    @Autowired
    private AnswerPresentedRepository answerPresentedRepository;
    @Autowired
    private AnswerFeedbackRepository answerFeedbackRepository;
    @Autowired
    private SessionRepository sessionRepository;
    @Autowired
    private MetricFactRepository metricFactRepository;

    private BusinessEventService businessEventService;
    private SatisfactionService satisfactionService;
    private BackendMetricCatalog catalog;

    @BeforeEach
    void setUp() {
        catalog = new BackendMetricCatalog();
        SqlMetricQueryAdapter adapter = new SqlMetricQueryAdapter(
                metricFactRepository,
                new ObjectMapper(),
                Clock.system(ZoneOffset.UTC),
                Duration.ofMinutes(10),
                catalog);
        BusinessEventMetricProjector projector = new BusinessEventMetricProjector(adapter, catalog);
        businessEventService = new BusinessEventService(
                businessEventRepository, projector, answerPresentedRepository);
        satisfactionService = new SatisfactionService(
                sessionRepository, answerFeedbackRepository, answerPresentedRepository);
    }

    // =========================================================================
    // Package F: F03, F04, F05, F06
    // =========================================================================

    @Test
    void f03_voteSwitchAndRepeatIdempotenceProjectExactQltMetricsWithoutMutatingSessionCsat() {
        String sessionId = "sess-f03";
        String answerId = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
        Session session = persistSession(SYS_A, PROD_A, sessionId);

        assertThat(businessEventService.ingestTrustedAnswerPresented(
                presentedReq(SYS_A, PROD_A, sessionId, answerId, "ap-" + answerId, "COMPLETED")))
                .isTrue();
        // Duplicate delivery is idempotent.
        assertThat(businessEventService.ingestTrustedAnswerPresented(
                presentedReq(SYS_A, PROD_A, sessionId, answerId, "ap-" + answerId, "COMPLETED")))
                .isFalse();

        // Initial vote: satisfied (repeat click stays idempotent).
        assertThat(satisfactionService.submitSatisfaction(sessionId, answerId, "satisfied", "helpful")).isTrue();
        assertThat(satisfactionService.submitSatisfaction(sessionId, answerId, "satisfied", "helpful")).isTrue();

        assertQltMetrics(1.0, 0.0, 1.0, 1.0);

        // Switch vote: satisfied -> unsatisfied (final state wins, never double counted).
        assertThat(satisfactionService.submitSatisfaction(sessionId, answerId, "unsatisfied", "inaccurate")).isTrue();

        assertQltMetrics(0.0, 1.0, 1.0, 0.0);

        // Session-level CSAT column remains untouched.
        Session reloaded = sessionRepository.findById(session.getId()).orElseThrow();
        assertThat(reloaded.getSatisfactionRating()).isNull();
        assertThat(answerFeedbackRepository.findAll()).hasSize(1);
    }

    @Test
    void f04_failedOrCancelledPresentationsExcludedFromDenominator() {
        String sessionId = "sess-f04";
        persistSession(SYS_A, PROD_A, sessionId);

        String okAnswer = "11111111111111111111111111111111";
        String errAnswer = "22222222222222222222222222222222";
        String cancelAnswer = "33333333333333333333333333333333";

        assertThat(businessEventService.ingestTrustedAnswerPresented(
                presentedReq(SYS_A, PROD_A, sessionId, okAnswer, "ap-ok", "COMPLETED"))).isTrue();
        assertThat(businessEventService.ingestTrustedAnswerPresented(
                presentedReq(SYS_A, PROD_A, sessionId, errAnswer, "ap-err", "ERROR"))).isTrue();
        assertThat(businessEventService.ingestTrustedAnswerPresented(
                presentedReq(SYS_A, PROD_A, sessionId, cancelAnswer, "ap-cancel", "CANCELLED"))).isTrue();

        assertThat(satisfactionService.submitSatisfaction(sessionId, okAnswer, "satisfied", "good")).isTrue();

        // Only the 1 COMPLETED answer enters QLT-023 denominator -> 1/1 = 1.0.
        assertQltMetrics(1.0, 0.0, 1.0, 1.0);
    }

    @Test
    void f05_feedbackBeforePresentationFailsClosedThenSucceedsOncePresented() {
        String sessionId = "sess-f05";
        String answerId = "44444444444444444444444444444444";
        persistSession(SYS_A, PROD_A, sessionId);

        // Before AnswerPresented exists, answer feedback must fail closed.
        assertThat(satisfactionService.submitSatisfaction(sessionId, answerId, "satisfied", "early")).isFalse();
        assertThat(answerFeedbackRepository.findAll()).isEmpty();

        // Once mbank_answer_presented is persisted, retry succeeds immediately.
        assertThat(businessEventService.ingestTrustedAnswerPresented(
                presentedReq(SYS_A, PROD_A, sessionId, answerId, "ap-" + answerId, "COMPLETED")))
                .isTrue();
        assertThat(satisfactionService.submitSatisfaction(sessionId, answerId, "satisfied", "retried")).isTrue();
        assertThat(answerFeedbackRepository.findAll()).hasSize(1);
    }

    @Test
    void f06_wrongSessionAndUnknownAnswerRejectedWithoutFallingBackToSessionCsat() {
        String sessionId = "sess-f06-owner";
        String otherSessionId = "sess-f06-other";
        String answerId = "55555555555555555555555555555555";
        Session owner = persistSession(SYS_A, PROD_A, sessionId);
        Session other = persistSession(SYS_A, PROD_A, otherSessionId);

        assertThat(businessEventService.ingestTrustedAnswerPresented(
                presentedReq(SYS_A, PROD_A, sessionId, answerId, "ap-" + answerId, "COMPLETED")))
                .isTrue();

        // Wrong session rejected.
        assertThat(satisfactionService.submitSatisfaction(otherSessionId, answerId, "unsatisfied", "spoof")).isFalse();
        // Unknown answer rejected.
        assertThat(satisfactionService.submitSatisfaction(sessionId, "nonexistent", "satisfied", "bad")).isFalse();
        // Invalid rating rejected.
        assertThat(satisfactionService.submitSatisfaction(sessionId, answerId, "amazing", "invalid")).isFalse();

        assertThat(answerFeedbackRepository.findAll()).isEmpty();
        assertThat(sessionRepository.findById(owner.getId()).orElseThrow().getSatisfactionRating()).isNull();
        assertThat(sessionRepository.findById(other.getId()).orElseThrow().getSatisfactionRating()).isNull();
    }

    // =========================================================================
    // Package C: C03, C05
    // =========================================================================

    @Test
    void c03_c05_resultCardCtrDeduplicatesIgnoresOrphansExcludesStaticTypesAndIsolatesSystems() throws InterruptedException {
        Instant from = Instant.now().minusSeconds(60);

        // Qualified impressions across four distinct card types (turn 1).
        ingestCardImpression(SYS_A, PROD_A, "sess-c", "t1", "srch-1", "card-deal", "exp-deal-1", "LOCAL_DEAL", 0);
        // Duplicate impression for same exposure must not inflate denominator.
        ingestCardImpression(SYS_A, PROD_A, "sess-c", "t1", "srch-1", "card-deal", "exp-deal-1", "LOCAL_DEAL", 0);
        ingestCardImpression(SYS_A, PROD_A, "sess-c", "t1", "srch-1", "card-mkt", "exp-mkt-1", "MARKETING_ACTIVITY", 1);
        ingestCardImpression(SYS_A, PROD_A, "sess-c", "t1", "srch-1", "card-pts", "exp-pts-1", "POINTS_PRODUCT", 2);
        ingestCardImpression(SYS_A, PROD_A, "sess-c", "t1", "srch-1", "card-rts", "exp-rts-1", "CARD_RIGHTS", 3);

        // Static balance/account/spec events must NEVER enter BUS-017 even if ingested.
        ingestCardImpression(SYS_A, PROD_A, "sess-c", "t1", "srch-1", "card-bal", "exp-bal-1", "balance", 4);
        ingestCardImpression(SYS_A, PROD_A, "sess-c", "t1", "srch-1", "card-acc", "exp-acc-1", "account", 5);
        ingestCardImpression(SYS_A, PROD_A, "sess-c", "t1", "srch-1", "card-spc", "exp-spc-1", "spec", 6);

        // Cross-turn same card_id with a NEW turn_id + search_id + exposure_id counts independently.
        ingestCardImpression(SYS_A, PROD_A, "sess-c", "t2", "srch-2", "card-deal", "exp-deal-2", "LOCAL_DEAL", 0);

        // Orphan click (no impression for exp-orphan) must NOT enter numerator.
        ingestCardClick(SYS_A, PROD_A, "sess-c", "t1", "srch-1", "card-orphan", "exp-orphan", "LOCAL_DEAL");

        // Ensure click createdAt is strictly after impression createdAt.
        Thread.sleep(15);

        // Clicks for exp-deal-1 (repeated twice -> counted once) and exp-deal-2 (cross-turn -> counted once).
        ingestCardClick(SYS_A, PROD_A, "sess-c", "t1", "srch-1", "card-deal", "exp-deal-1", "LOCAL_DEAL");
        ingestCardClick(SYS_A, PROD_A, "sess-c", "t1", "srch-1", "card-deal", "exp-deal-1", "LOCAL_DEAL");
        ingestCardClick(SYS_A, PROD_A, "sess-c", "t2", "srch-2", "card-deal", "exp-deal-2", "LOCAL_DEAL");

        // System B impression must NOT leak into System A's BUS-017.
        ingestCardImpression(SYS_B, PROD_B, "sess-b", "tb", "srch-b", "card-b", "exp-b", "LOCAL_DEAL", 0);

        Instant to = Instant.now().plusSeconds(60);
        List<BusinessEvent> allEvents = businessEventRepository.findAll();

        // System A: 5 qualified exposures (exp-deal-1, exp-mkt-1, exp-pts-1, exp-rts-1, exp-deal-2),
        // 2 clicked exposures (exp-deal-1, exp-deal-2) -> BUS-017 = 2/5 = 0.4.
        MetricQuery queryA = catalog.governQuery("BUS-017", null, from, to, "5m", Map.of())
                .withGrantedSystemKeys(List.of(SYS_A, SYS_B))
                .withSystemKey(SYS_A);
        MetricQueryResult resultA = BusinessEventFunnelQuery.evaluate(
                queryA, allEvents, to, Duration.ofMinutes(10));
        assertThat(resultA.status()).isEqualTo(MetricDataStatus.FRESH);
        MetricPoint latestA = resultA.points().get(resultA.points().size() - 1);
        assertThat(latestA.value()).isCloseTo(0.4, within(1e-9));
        assertThat(latestA.count()).isEqualTo(5.0);

        // System B: 1 exposure, 0 clicks -> BUS-017 = 0.0 (isolated from System A).
        MetricQuery queryB = catalog.governQuery("BUS-017", null, from, to, "5m", Map.of())
                .withGrantedSystemKeys(List.of(SYS_A, SYS_B))
                .withSystemKey(SYS_B);
        MetricQueryResult resultB = BusinessEventFunnelQuery.evaluate(
                queryB, allEvents, to, Duration.ofMinutes(10));
        assertThat(resultB.status()).isEqualTo(MetricDataStatus.FRESH);
        MetricPoint latestB = resultB.points().get(resultB.points().size() - 1);
        assertThat(latestB.value()).isCloseTo(0.0, within(1e-9));
        assertThat(latestB.count()).isEqualTo(1.0);
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private Session persistSession(String systemKey, String producer, String sessionId) {
        return sessionRepository.saveAndFlush(Session.builder()
                .systemKey(systemKey)
                .producer(producer)
                .sessionId(sessionId)
                .userId(USER)
                .channel("mobile")
                .startTime(Instant.now().minusSeconds(10))
                .status("ACTIVE")
                .build());
    }

    private BusinessEventIngestRequest presentedReq(
            String systemKey, String producer, String sessionId,
            String answerId, String eventId, String answerStatus) {
        BusinessEventIngestRequest req = new BusinessEventIngestRequest();
        req.setSystemKey(systemKey);
        req.setProducer(producer);
        req.setEventId(eventId);
        req.setEventType("mbank_answer_presented");
        req.setSessionId(sessionId);
        req.setTurnId(answerId);
        req.setTraceId(answerId);
        req.setAnswerId(answerId);
        req.setAnswerStatus(answerStatus);
        req.setPresentationVersion(1);
        req.setUserId(USER);
        req.setChannel("mobile");
        return req;
    }

    private void ingestCardImpression(
            String systemKey, String producer, String sessionId, String turnId,
            String searchId, String cardId, String exposureId, String cardType, int position) {
        BusinessEventIngestRequest req = new BusinessEventIngestRequest();
        req.setSystemKey(systemKey);
        req.setProducer(producer);
        req.setEventId("rc-imp-" + exposureId);
        req.setEventType("mbank_result_card_impression");
        req.setSessionId(sessionId);
        req.setTurnId(turnId);
        req.setSearchId(searchId);
        req.setCardId(cardId);
        req.setExposureId(exposureId);
        req.setCardType(cardType);
        req.setPosition(position);
        req.setPage("chat");
        req.setUserId(USER);
        req.setChannel("mobile");
        businessEventService.ingestTrustedBrowserEvent(req);
    }

    private void ingestCardClick(
            String systemKey, String producer, String sessionId, String turnId,
            String searchId, String cardId, String exposureId, String cardType) {
        BusinessEventIngestRequest req = new BusinessEventIngestRequest();
        req.setSystemKey(systemKey);
        req.setProducer(producer);
        req.setEventId("rc-clk-" + exposureId);
        req.setEventType("mbank_result_card_click");
        req.setSessionId(sessionId);
        req.setTurnId(turnId);
        req.setSearchId(searchId);
        req.setCardId(cardId);
        req.setExposureId(exposureId);
        req.setCardType(cardType);
        req.setActionType("open");
        req.setPage("chat");
        req.setUserId(USER);
        req.setChannel("mobile");
        businessEventService.ingestTrustedBrowserEvent(req);
    }

    private void assertQltMetrics(double likes, double dislikes, double feedbackRate, double likeShare) {
        Instant from = Instant.now().minusSeconds(60);
        Instant to = Instant.now().plusSeconds(60);
        List<AnswerPresented> presented = answerPresentedRepository.findAll();
        List<AnswerFeedback> feedback = answerFeedbackRepository.findAll();

        assertThat(lastValue("QLT-021", from, to, presented, feedback)).isCloseTo(likes, within(1e-9));
        assertThat(lastValue("QLT-022", from, to, presented, feedback)).isCloseTo(dislikes, within(1e-9));
        assertThat(lastValue("QLT-023", from, to, presented, feedback)).isCloseTo(feedbackRate, within(1e-9));
        assertThat(lastValue("QLT-031", from, to, presented, feedback)).isCloseTo(likeShare, within(1e-9));
    }

    private double lastValue(
            String metricId, Instant from, Instant to,
            List<AnswerPresented> presented, List<AnswerFeedback> feedback) {
        MetricQuery query = catalog.governQuery(metricId, null, from, to, "5m", Map.of())
                .withGrantedSystemKeys(List.of(SYS_A))
                .withSystemKey(SYS_A);
        MetricQueryResult result = AnswerFeedbackFunnelQuery.evaluate(
                query, presented, feedback, to, Duration.ofMinutes(10));
        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        return result.points().get(result.points().size() - 1).value();
    }
}
