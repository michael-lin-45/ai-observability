package com.observability.lifecycle.spi;

/**
 * Delivery port. Implementations must make idempotencyKey durable across retries.
 *
 * <p>The {@code systemKey} is the trusted attribution of the fact supplied by the host; the
 * outbox persists it once at enqueue time and must never re-guess it from registration config
 * on retry or restart (design §N.6 R09). A blank system key is rejected — the demo system is
 * never a default.
 */
@FunctionalInterface
public interface ReliableFactPublisher<T> {
    PublishResult publish(String systemKey, String idempotencyKey, T fact);
}
