package com.observability.lifecycle.spi;

/** Delivery port. Implementations must make idempotencyKey durable across retries. */
@FunctionalInterface
public interface ReliableFactPublisher<T> {
    PublishResult publish(String idempotencyKey, T fact);
}
