package com.observability.metrics.history;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.observability.metrics.history.HistoryRangeQuery.*;
import static com.observability.metrics.history.HistoryRangeQuery.Kind.*;
import static com.observability.metrics.history.HistoryRangeQuery.Status.*;

public class HistoryRangeQueryTest {
    private static final Instant MID = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant START = MID.minus(1, ChronoUnit.DAYS);
    private static final Instant END = MID.plus(1, ChronoUnit.DAYS);
    private static final Scope A = new Scope("sys-a", "REL-016", Map.of());
    private static final Set<String> AUTH = Set.of("sys-a");
    private static final Request BOTH = new Request(A, START, END, "v2", false, false);

    private static class Fixture implements Source {
        private final List<Kind> calls = new ArrayList<>();
        String oldRevision = "r1";
        String oldVersion = "v2";
        boolean expired;
        boolean missing;
        Status oldStatus = VERIFIED;
        boolean drift;

        public String revision(Slice slice) {
            return drift && !calls.isEmpty() ? "r2" : "r1";
        }

        public Optional<Reading> load(Slice slice, Kind kind) {
            calls.add(kind);
            boolean old = !slice.toInclusive().isAfter(MID);
            if (old && missing) return Optional.empty();
            if (old && expired) {
                if (kind == DETAIL) return Optional.empty();
                Status status = slice.scope().tags().isEmpty() ? oldStatus : MISSING_TAGS;
                return Optional.of(new Reading(slice, kind, oldVersion, oldRevision, status, 12, false, false));
            }
            if (kind == DAILY) {
                if (!old) return Optional.empty();
                return Optional.of(new Reading(slice, kind, oldVersion, oldRevision, oldStatus, 3, true, false));
            }
            long value = expired ? 3 :
                    (slice.contains(MID.minusNanos(1)) ? 1 : 0)
                    + (slice.contains(MID) ? 2 : 0)
                    + (slice.contains(MID.plusNanos(1)) ? 4 : 0);
            return Optional.of(new Reading(slice, kind, "v2", "r1", VERIFIED, value, true, true));
        }
    }

    @Test
    void midnightAndInvalidation() {
        Fixture f = new Fixture();
        Result both = read(BOTH, AUTH, END, f);
        check(both.exactTotal().orElseThrow() == 7 && f.calls.equals(List.of(DAILY, DAILY, DETAIL)));
        check(both.parts().get(0).value().orElseThrow() == 3 && both.parts().get(1).value().orElseThrow() == 4);
        check(both.parts().get(0).slice().toInclusive().equals(both.parts().get(1).slice().fromExclusive()));
        System.out.println("PLT-TC-035 " + both);
        f.oldRevision = "r0";
        Result stale = read(BOTH, AUTH, END, f);
        check(stale.exactTotal().orElseThrow() == 7 && stale.parts().get(0).kind() == DETAIL);
        System.out.println("PLT-TC-035 stale " + stale);
        check(read(new Request(A, START, MID, "v2", false, false), AUTH, END, f).exactTotal().orElseThrow() == 3);
        check(read(new Request(A, MID, END, "v2", false, false), AUTH, END, f).exactTotal().orElseThrow() == 4);
        f.calls.clear();
        Result crop = read(new Request(A, MID.minusNanos(1), MID.plusNanos(1), "v2", false, false),
                AUTH, MID.plusNanos(1), f);
        check(crop.exactTotal().orElseThrow() == 6 && f.calls.equals(List.of(DETAIL, DETAIL)));
        check(read(new Request(A, MID.plusNanos(1), END, "v2", false, false), AUTH, END, f)
                .exactTotal().orElseThrow() == 0);
        f.drift = true;
        f.calls.clear();
        gap(read(BOTH, AUTH, END, f), STALE);
    }

    @Test
    void retainedDaysCannotCertifyFinerWindows() {
        Fixture f = new Fixture();
        f.expired = true;
        Result retained = read(BOTH, AUTH, END, f);
        check(retained.exactTotal().orElseThrow() == 15);
        System.out.println("PLT-TC-036 " + retained);
        gap(read(new Request(A, START, END, "v2", true, false), AUTH, END, f), MISSING_MINUTES);
        gap(read(new Request(A, START, END, "v2", false, true), AUTH, END, f), MISSING_PREDECESSOR);
        Scope tag = new Scope("sys-a", "REL-016", Map.of("route", "r"));
        gap(read(new Request(tag, START, END, "v2", false, false), AUTH, END, f), MISSING_TAGS);
        f.oldVersion = null;
        gap(read(BOTH, AUTH, END, f), UNVERSIONED);
        f.oldVersion = "v1";
        gap(read(BOTH, AUTH, END, f), WRONG_VERSION);
        f.oldVersion = "v2";
        f.oldRevision = "r0";
        gap(read(BOTH, AUTH, END, f), STALE);
        f.oldRevision = "r1";
        f.oldStatus = WAITING;
        gap(read(BOTH, AUTH, END, f), WAITING);
        f.missing = true;
        Result missing = read(BOTH, AUTH, END, f);
        gap(missing, MISSING);
        check(missing.parts().get(1).value().orElseThrow() == 3);
    }

    @Test
    void rejectUntrustedBoundsAndScopes() {
        Fixture f = new Fixture();
        reject(SecurityException.class, () -> read(BOTH, Set.of("sys-b"), END, f));
        reject(IllegalArgumentException.class, () -> read(BOTH, AUTH, MID, f));
        reject(IllegalArgumentException.class, () -> new Request(A, START, START, "v2", false, false));
        reject(IllegalArgumentException.class, () -> new Request(A, START,
                START.plus(31, ChronoUnit.DAYS).plusNanos(1), "v2", false, false));
        check(f.calls.isEmpty());
        Request max = new Request(A, START, START.plus(31, ChronoUnit.DAYS), "v2", false, false);
        check(read(max, AUTH, max.toInclusive(), f).parts().size() == 31);
        reject(IllegalStateException.class, () -> read(BOTH, AUTH, END, new Fixture() {
            public Optional<Reading> load(Slice slice, Kind kind) {
                Scope other = new Scope("sys-b", "REL-016", Map.of());
                return super.load(new Slice(other, slice.fromExclusive(), slice.toInclusive()), kind);
            }
        }));
    }

    @Test
    void malformedCountsAndMissingProof() {
        Fixture unproven = new Fixture() {
            public String revision(Slice slice) {
                return null;
            }
            public Optional<Reading> load(Slice slice, Kind kind) {
                throw new AssertionError("No reads without revision proof");
            }
        };
        gap(read(BOTH, AUTH, END, unproven), UNVERSIONED);
        gap(read(BOTH, AUTH, END, fixed(-1, VERIFIED)), INVALID_COUNT);
        gap(read(BOTH, AUTH, END, fixed(1, PARTIAL)), PARTIAL);
        gap(read(BOTH, AUTH, END, fixed(1, UNSETTLED)), UNSETTLED);
        gap(read(new Request(A, START, END, "v2", true, false), AUTH, END, fixed(1, VERIFIED)),
                MISSING_MINUTES);
        Result overflow = read(BOTH, AUTH, END, fixed(Long.MAX_VALUE, VERIFIED));
        reject(ArithmeticException.class, overflow::exactTotal);
    }

    private static Source fixed(long value, Status status) {
        return new Fixture() {
            public Optional<Reading> load(Slice slice, Kind kind) {
                return Optional.of(new Reading(slice, kind, "v2", "r1", status, value, true, false));
            }
        };
    }

    @Test
    void trendAndLegacyWaiting() {
        List<Slice> trend = slices(A, START, START.plus(90, ChronoUnit.DAYS));
        check(trend.size() == 90 && trend.get(89).toInclusive().equals(START.plus(90, ChronoUnit.DAYS)));
        reject(IllegalArgumentException.class, () -> slices(A, START, START));
        Fixture waiting = new Fixture();
        waiting.oldStatus = WAITING;
        waiting.oldVersion = null;
        waiting.oldRevision = "r0";
        gap(read(BOTH, AUTH, END, waiting), WAITING);
        check(waiting.calls.equals(List.of(DAILY, DAILY, DETAIL)));
        waiting.oldVersion = "v2";
        gap(read(BOTH, AUTH, END, waiting), WAITING);
    }

    @Test
    void deterministicMinutePairs() {
        List<HistoryCapacityGenerator.Sample> samples = HistoryCapacityGenerator.stream(MID, 7).toList();
        check(samples.size() == 14 && samples.equals(HistoryCapacityGenerator.stream(MID, 7).toList()));
        check(samples.stream().map(HistoryCapacityGenerator.Sample::requestId).distinct().count() == 14);
        int[] input = {2, 3, 4, 5, 6, 7, 1};
        int[] output = {2, 3, 1, 2, 3, 1, 2};
        for (int i = 0; i < samples.size(); i++) {
            var sample = samples.get(i);
            int factor = i % 2 + 1;
            check(sample.systemKey().equals(factor == 1 ? "sys-a" : "sys-b"));
            check(sample.minute() == i / 2 + 1 && sample.observedAt().equals(MID.plusSeconds(60L * sample.minute())));
            check(sample.input() == input[i / 2] * factor && sample.output() == output[i / 2] * factor);
        }
        reject(IllegalArgumentException.class, () -> HistoryCapacityGenerator.stream(MID.plusNanos(1), 7));
        reject(IllegalArgumentException.class, () -> HistoryCapacityGenerator.stream(MID, 0));
    }

    private static void gap(Result result, Status expected) {
        Part old = result.parts().get(0);
        check(old.slice().fromExclusive().equals(START) && old.slice().toInclusive().equals(MID));
        check(old.status() == expected && old.value().isEmpty() && result.exactTotal().isEmpty());
        System.out.println("Uncovered " + old);
    }

    private static void reject(Class<? extends RuntimeException> expected, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException error) {
            if (expected.isInstance(error)) return;
            throw error;
        }
        throw new AssertionError("Expected " + expected.getName());
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }

    public static void main(String[] args) {
        var tests = new HistoryRangeQueryTest();
        tests.midnightAndInvalidation();
        tests.retainedDaysCannotCertifyFinerWindows();
        tests.rejectUntrustedBoundsAndScopes();
        tests.malformedCountsAndMissingProof();
        tests.trendAndLegacyWaiting();
        tests.deterministicMinutePairs();
        System.out.println("PASS: 6 offline history checks, 7-minute generator sample only");
    }
}
