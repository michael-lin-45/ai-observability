package com.observability.metrics;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF"
})
class ClockSkewRejectionQueryIntegrationTest {

    @Autowired
    private ObsMetricRejectionRepository repository;

    @Test
    void aggregateIncludesOnlyTheTwoClockSkewReasonsAcrossSystems() {
        repository.saveAndFlush(row("system-a", "chat", "CLOCK_SKEW_NEGATIVE_DURATION", 2));
        repository.saveAndFlush(row("system-b", "tool", "CLOCK_SKEW_OUT_OF_ORDER", 3));
        repository.saveAndFlush(row("system-a", "token", "UNMAPPED", 101));

        assertThat(repository.sumClockSkewCounts()).isEqualTo(5);
        assertThat(repository.sumClockSkewCountsScoped(java.util.List.of("system-a"))).isEqualTo(2);
        assertThat(repository.sumClockSkewCountsScoped(java.util.List.of("system-b"))).isEqualTo(3);
        assertThat(repository.sumClockSkewCountsScoped(java.util.List.of("unknown"))).isZero();
    }

    private static ObsMetricRejection row(String system, String name, String reason, long count) {
        ObsMetricRejection row = new ObsMetricRejection();
        row.setSystemKey(system);
        row.setSourceMetricName(name);
        row.setReason(reason);
        row.setCountValue(count);
        row.setFirstSeenAt(Instant.parse("2026-09-28T00:00:00Z"));
        row.setLastSeenAt(Instant.parse("2026-09-28T00:01:00Z"));
        return row;
    }
}
