package com.observability.lifecycle.spi;

/** Sends an already-governed serialized fact using the stable key supplied by the outbox. */
@FunctionalInterface
public interface ReliableFactTransport {
    PublishResult send(String idempotencyKey, String safePayloadJson);
}
