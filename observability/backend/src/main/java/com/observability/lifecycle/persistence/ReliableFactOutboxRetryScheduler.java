package com.observability.lifecycle.persistence;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Recovers due reliable facts after transient failures or an application restart.
 *
 * <p>The host must provide a real publisher/transport. This scheduler deliberately does not
 * create a default transport; its scheduled callback is a no-op until a publisher is wired.</p>
 */
@Component
@ConditionalOnProperty(
        prefix = "observability.lifecycle.reliable-fact.retry",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true)
public final class ReliableFactOutboxRetryScheduler {
    private final ObjectProvider<JdbcReliableFactPublisher<?>> publishers;
    private final int batchSize;

    public ReliableFactOutboxRetryScheduler(
            ObjectProvider<JdbcReliableFactPublisher<?>> publishers,
            @org.springframework.beans.factory.annotation.Value(
                    "${observability.lifecycle.reliable-fact.retry.batch-size:100}") int batchSize) {
        if (batchSize < 1) {
            throw new IllegalArgumentException("reliable-fact retry batch-size must be positive");
        }
        this.publishers = publishers;
        this.batchSize = batchSize;
    }

    @Scheduled(fixedDelayString =
            "${observability.lifecycle.reliable-fact.retry.fixed-delay-ms:5000}")
    public void dispatchDueFacts() {
        publishers.ifAvailable(publisher -> publisher.retryDue(batchSize));
    }
}
