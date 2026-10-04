package com.observability.lifecycle.persistence;

import com.observability.lifecycle.spi.PublishResult;
import com.observability.lifecycle.spi.ReliableFactPublisher;
import com.observability.lifecycle.spi.ReliableFactTransport;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.TestPropertySource;

import javax.sql.DataSource;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

@SpringJUnitConfig(ReliableFactOutboxRetrySchedulerTest.Config.class)
@TestPropertySource(properties = {
        "observability.lifecycle.reliable-fact.retry.fixed-delay-ms=100",
        "observability.lifecycle.reliable-fact.retry.batch-size=4"
})
class ReliableFactOutboxRetrySchedulerTest {
    @Autowired
    private ReliableFactPublisher<String> publisher;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private List<String> deliveredKeys;

    @Autowired
    private CountDownLatch retryDelivered;

    @Autowired
    private ApplicationContext applicationContext;

    @Test
    void persistedRetryIsDispatchedByScheduledRecoveryWithTheOriginalKey() throws Exception {
        assertThat(publisher.publish("mbank-demo", "event-retry-1", "{\"event\":\"turn.completed\"}"))
                .isEqualTo(PublishResult.RETRYABLE_REJECTION);

        assertThat(applicationContext.getBeansOfType(ReliableFactOutboxRetryScheduler.class)).hasSize(1);

        assertThat(retryDelivered.await(3, TimeUnit.SECONDS)).isTrue();
        awaitStatus("event-retry-1", "DELIVERED");
        assertThat(jdbc.queryForObject(
                "SELECT attempt_count FROM reliable_fact_outbox WHERE idempotency_key = ?",
                Integer.class, "event-retry-1")).isEqualTo(2);
        assertThat(deliveredKeys).containsExactly("event-retry-1", "event-retry-1");
    }

    private void awaitStatus(String key, String expected) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        String status = null;
        while (System.nanoTime() < deadline) {
            status = jdbc.queryForObject(
                    "SELECT status FROM reliable_fact_outbox WHERE idempotency_key = ?",
                    String.class, key);
            if (expected.equals(status)) {
                return;
            }
            Thread.sleep(10);
        }
        assertThat(status).isEqualTo(expected);
    }

    @Configuration
    @EnableScheduling
    @Import(ReliableFactOutboxRetryScheduler.class)
    static class Config {
        @Bean
        DataSource dataSource() {
            JdbcDataSource dataSource = new JdbcDataSource();
            dataSource.setURL("jdbc:h2:mem:reliable-fact-retry-scheduler;DB_CLOSE_DELAY=-1");
            return dataSource;
        }

        @Bean
        JdbcTemplate jdbcTemplate(DataSource dataSource) {
            return new JdbcTemplate(dataSource);
        }

        @Bean
        InitializingBean reliableFactSchema(JdbcTemplate jdbc) {
            return () -> jdbc.execute("""
                    CREATE TABLE reliable_fact_outbox (
                      id BIGINT AUTO_INCREMENT PRIMARY KEY,
                      idempotency_key VARCHAR(128) NOT NULL UNIQUE,
                      system_key VARCHAR(64) NOT NULL,
                      payload_sha256 CHAR(64) NOT NULL,
                      safe_payload_json CLOB NOT NULL,
                      status VARCHAR(24) NOT NULL,
                      attempt_count INT NOT NULL DEFAULT 0,
                      next_attempt_at TIMESTAMP NOT NULL,
                      lease_until TIMESTAMP,
                      claim_token VARCHAR(64),
                      last_result VARCHAR(32) NOT NULL,
                      created_at TIMESTAMP NOT NULL,
                      updated_at TIMESTAMP NOT NULL
                    )
                    """);
        }

        @Bean
        AtomicInteger transportAttempts() {
            return new AtomicInteger();
        }

        @Bean
        List<String> deliveredKeys() {
            return new CopyOnWriteArrayList<>();
        }

        @Bean
        CountDownLatch retryDelivered() {
            return new CountDownLatch(1);
        }

        @Bean
        ReliableFactTransport reliableFactTransport(
                AtomicInteger transportAttempts,
                List<String> deliveredKeys,
                CountDownLatch retryDelivered) {
            return (key, payload) -> {
                deliveredKeys.add(key);
                if (transportAttempts.incrementAndGet() == 1) {
                    return PublishResult.RETRYABLE_REJECTION;
                }
                retryDelivered.countDown();
                return PublishResult.ACCEPTED;
            };
        }

        @Bean
        JdbcReliableFactPublisher<String> reliableFactPublisher(
                DataSource dataSource,
                ReliableFactTransport transport) {
            return new JdbcReliableFactPublisher<>(
                    dataSource,
                    transport,
                    payload -> payload,
                    Clock.systemUTC(),
                    Duration.ofSeconds(2),
                    Duration.ofMillis(1),
                    Duration.ofSeconds(1));
        }
    }
}
