package com.observability.dto;

import java.time.Instant;

/**
 * Privacy-safe projection of a single deduplicated logical model call
 * (auxiliary model call or collected generation call).
 *
 * <p>Never carries prompts, responses, user profiles, location coordinates,
 * candidate ID lists, vector payloads, product text, headers, or auth data.</p>
 */
public record AuxModelCallVO(
        String traceId,
        String spanId,
        String parentSpanId,
        String nodeSpanId,
        String systemKey,
        String kind,
        String operation,
        String model,
        String version,
        Instant startTime,
        Long durationMs,
        String outcome,
        String statusCode,
        boolean failed,
        boolean degradedEmpty,
        int attemptCount,
        int retryCount,
        int childHttpAttemptCount,
        int failedHttpAttemptCount,
        Integer itemCount,
        Integer candidateCount,
        Integer resultCount,
        String usageState,
        Long inputTokens,
        Long outputTokens,
        Long totalTokens,
        String unit,
        String usageReason,
        String errorCode
) {}
