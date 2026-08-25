package com.observability.metrics;

import com.observability.repository.MetricIngestBatchRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF"
})
class MetricCompatibilityGuardContractTest {

    @Autowired
    private MetricIngestBatchRepository repository;

    @Test
    void claimsCollectorBatchAtMostOnceAcrossRetries() {
        SqlMetricCompatibilityGuard guard = new SqlMetricCompatibilityGuard(repository);
        Instant now = Instant.parse("2026-08-25T10:04:00Z");

        assertThat(guard.claim("a".repeat(64), now)).isTrue();
        assertThat(guard.claim("a".repeat(64), now.plusSeconds(1))).isFalse();
        assertThat(repository.countByFingerprint("a".repeat(64))).isEqualTo(1);
    }

    @Test
    void concurrentClaimsHaveExactlyOneWinnerAndNoFailure() throws Exception {
        SqlMetricCompatibilityGuard guard = new SqlMetricCompatibilityGuard(repository);
        String fingerprint = "b".repeat(64);
        int workers = 2;
        CountDownLatch ready = new CountDownLatch(workers);
        CountDownLatch start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(workers);
        try {
            var futures = java.util.stream.IntStream.range(0, workers)
                    .mapToObj(ignored -> executor.submit(() -> {
                        ready.countDown();
                        start.await(5, TimeUnit.SECONDS);
                        return guard.claim(fingerprint, Instant.now());
                    }))
                    .toList();
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            List<Boolean> results = futures.stream().map(future -> {
                try {
                    return future.get(10, TimeUnit.SECONDS);
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
            }).toList();

            assertThat(results).containsExactlyInAnyOrder(true, false);
        } finally {
            executor.shutdownNow();
        }
        assertThat(repository.countByFingerprint(fingerprint)).isEqualTo(1);
    }
}
