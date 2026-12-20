package com.observability.session;

import java.time.Instant;
import java.util.Map;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * B1-L9-03 并发冲突守恒（§N.10.2 #4）：同一 event 并发投递只落一份事实，另一路在**已回滚事务
 * 之外**核实后回 200 DUPLICATE，绝不 500；不同 event 抢同一 sequence 一成功一 409。
 * 两个事务必须真的并发（独立物理事务），串行重放不能替代本用例。
 */
// 覆盖 @DataJpaTest 默认的事务包装：并发场景需要每条投递各自持有物理事务
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF",
        "spring.application.name=session-ingest-concurrency"
})
@Import({
        com.observability.support.SessionProducerFixture.class,
        JacksonAutoConfiguration.class,
        SessionEventIngestService.class,
        SessionMaterializer.class
})
class SessionEventIngestConcurrencyTest {

    @Autowired
    private SessionEventIngestService ingestService;

    @Autowired
    private SessionInboxEventRepository inboxRepository;

    @Autowired
    private SessionFactEventRepository factRepository;

    @Autowired
    private SessionRepository sessionRepository;

    @Autowired
    private SessionTurnRepository turnRepository;

    @Test
    void theSameEventRacingOnTwoTransactionsYieldsOneFactAndOneDuplicate() throws Exception {
        SessionEventIngestRequest event = event("session-race-same", "event-race-same", 1, "TURN_COMPLETED", "turn-1");

        List<SessionEventIngestResult> results = raceTwoIngests(event, event);

        assertThat(results)
                .extracting(SessionEventIngestResult::outcome)
                .containsExactlyInAnyOrder(
                        SessionEventIngestOutcome.ACCEPTED, SessionEventIngestOutcome.DUPLICATE);
        // 守恒：一条 inbox、一条事实、一行投影轮次，另一路不产生第二份
        assertThat(inboxRepository.count()).isEqualTo(1L);
        assertThat(factRepository.count()).isEqualTo(1L);
        assertThat(sessionRepository.count()).isEqualTo(1L);
        assertThat(turnRepository.count()).isEqualTo(1L);
    }

    @Test
    void differentEventsRacingOnTheSameSequenceYieldAcceptedAndConflictNot500() throws Exception {
        // 独立 session：本类不回滚（NOT_SUPPORTED），测试 1 已占用 (producer-race, session-race-same, seq=1)
        SessionEventIngestRequest first = event("session-race-seq", "event-race-seq-a", 1, "TURN_COMPLETED", "turn-1");
        SessionEventIngestRequest second = event("session-race-seq", "event-race-seq-b", 1, "TURN_COMPLETED", "turn-1");

        List<SessionEventIngestResult> results = raceTwoIngests(first, second);

        assertThat(results)
                .extracting(SessionEventIngestResult::outcome)
                .containsExactlyInAnyOrder(
                        SessionEventIngestOutcome.ACCEPTED, SessionEventIngestOutcome.SEQUENCE_CONFLICT);
        // 守恒：赢家的 sequence 只留一份事实
        assertThat(factRepository.count()).isEqualTo(2L);
        assertThat(turnRepository.count()).isEqualTo(2L);
    }

    /** 两条投递各自在独立线程/事务里同时执行；任何一路抛异常都会让 Future.get 冒出来（即 500 路径）。 */
    private List<SessionEventIngestResult> raceTwoIngests(SessionEventIngestRequest a,
                                                          SessionEventIngestRequest b) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<SessionEventIngestResult> left = pool.submit(() -> {
                start.await();
                return ingestService.ingest(a);
            });
            Future<SessionEventIngestResult> right = pool.submit(() -> {
                start.await();
                return ingestService.ingest(b);
            });
            start.countDown();
            return List.of(left.get(30, TimeUnit.SECONDS), right.get(30, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
    }

    static SessionEventIngestRequest event(String sessionId, String eventId, long sequence,
                                            String eventType, String turnId) {
        return new SessionEventIngestRequest(
                "1.0",
                eventId,
                eventType,
                Instant.parse("2026-10-03T08:00:00Z"),
                "producer-race",
                sessionId,
                turnId,
                sequence,
                null,
                null,
                null,
                null,
                "COMPLETED",
                null,
                Map.of("intent", "transfer", "tokens", 10, "duration_ms", 320));
    }
}
