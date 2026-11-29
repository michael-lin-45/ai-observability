package com.observability.alert;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Objects;
import java.util.TreeMap;

/** Deterministic for-duration, firing, deduplication and recovery lifecycle. */
public final class AlertLifecycleStateMachine {

    public Transition decide(
            AlertRuleDefinition rule,
            RuleEvaluationResult evaluation,
            State previous,
            Instant at) {
        return decide(rule, null, evaluation, previous, at);
    }

    public Transition decide(
            AlertRuleDefinition rule,
            String systemKey,
            RuleEvaluationResult evaluation,
            State previous,
            Instant at) {
        Objects.requireNonNull(rule, "rule");
        Objects.requireNonNull(evaluation, "evaluation");
        Objects.requireNonNull(previous, "previous");
        Objects.requireNonNull(at, "at");
        if (!rule.enabled() || !evaluation.hasFreshNumericEvidence()) {
            return new Transition(Action.NO_DATA, previous, previous.fingerprint());
        }
        if (!rule.isBreached(evaluation.value())) {
            if (previous.firing()) {
                return new Transition(Action.RESOLVE, State.empty(), previous.fingerprint());
            }
            return new Transition(Action.NONE, State.empty(), previous.fingerprint());
        }
        if (previous.firing()) {
            return new Transition(Action.NONE, previous, previous.fingerprint());
        }

        Instant startedAt = previous.breachStartedAt() == null
                ? at : previous.breachStartedAt();
        String fingerprint = previous.fingerprint() == null
                ? fingerprint(rule, systemKey, startedAt) : previous.fingerprint();
        State pending = new State(startedAt, false, fingerprint);
        if (Duration.between(startedAt, at).compareTo(rule.forDuration()) < 0) {
            return new Transition(Action.HOLD, pending, fingerprint);
        }
        State firing = new State(startedAt, true, fingerprint);
        return new Transition(Action.FIRE, firing, fingerprint);
    }

    static String fingerprint(AlertRuleDefinition rule, Instant startedAt) {
        return fingerprint(rule, null, startedAt);
    }

    static String fingerprint(AlertRuleDefinition rule, String systemKey, Instant startedAt) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            update(digest, rule.ruleId());
            update(digest, rule.version());
            update(digest, rule.metricId());
            update(digest, new TreeMap<>(rule.scope()).toString());
            if (systemKey != null && !systemKey.isBlank()) {
                update(digest, systemKey);
            }
            update(digest, startedAt.toString());
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    private static void update(MessageDigest digest, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
        digest.update(bytes);
    }

    public enum Action {
        HOLD,
        FIRE,
        RESOLVE,
        NONE,
        NO_DATA
    }

    public record State(Instant breachStartedAt, boolean firing, String fingerprint) {
        public static State empty() {
            return new State(null, false, null);
        }
    }

    public record Transition(Action action, State state, String fingerprint) {
        public Transition {
            Objects.requireNonNull(action, "action");
            Objects.requireNonNull(state, "state");
        }
    }
}
