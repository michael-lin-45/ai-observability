package com.observability.metrics.history;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;

/**
 * UTC history selection for additive counts behind MetricQueryPort. Each read covers one
 * authorized series. Supply canonical filters and a version binding the source and formula.
 * This is not a store, a cumulative differencer or an aggregator for ratios/percentiles.
 */
public final class HistoryRangeQuery {
    private HistoryRangeQuery() {}

    public enum Kind { DAILY, DETAIL }
    public enum Status {
        VERIFIED, MISSING, UNVERSIONED, WRONG_VERSION, STALE, WAITING, PARTIAL,
        MISSING_PREDECESSOR, MISSING_MINUTES, MISSING_TAGS, UNSETTLED, INVALID_COUNT
    }

    public record Scope(String systemKey, String metricId, Map<String, String> tags) {
        public Scope {
            if (blank(systemKey) || blank(metricId)) {
                throw new IllegalArgumentException("System and metric are required");
            }
            tags = Map.copyOf(tags);
        }
    }

    public record Request(Scope scope, Instant fromExclusive, Instant toInclusive, String version,
                          boolean minutePrecision, boolean needsPredecessor) {
        public Request {
            Objects.requireNonNull(scope);
            Duration length = Duration.between(fromExclusive, toInclusive);
            if (blank(version) || length.isNegative() || length.isZero()
                    || length.compareTo(Duration.ofDays(31)) > 0) {
                throw new IllegalArgumentException("Require a version and a positive range of at most 31 days");
            }
        }
    }

    public record Slice(Scope scope, Instant fromExclusive, Instant toInclusive) {
        public boolean contains(Instant end) {
            return end.isAfter(fromExclusive) && !end.isAfter(toInclusive);
        }
    }

    public record Reading(Slice slice, Kind kind, String version, String revision, Status status,
                          long value, boolean predecessorVerified, boolean minuteVerified) {
        public Reading {
            Objects.requireNonNull(status);
        }
    }

    /**
     * Bind to the caller's consistent snapshot. Revision must cover all contributing partitions
     * and predecessor dependencies. Missing revision means unknown, never revision zero.
     * VERIFIED certifies complete, settled, deduplicated coverage for these exact bounds and
     * tags, including an independently proved zero. An empty scan alone cannot certify zero.
     * DETAIL uses strictly clipped facts and existing counter semantics. Return empty for
     * unavailable storage, or a non-VERIFIED status to explain incomplete coverage.
     */
    public interface Source {
        String revision(Slice slice);
        Optional<Reading> load(Slice slice, Kind kind);
    }

    public record Part(Slice slice, Kind kind, Status status, OptionalLong value) {}

    public record Result(List<Part> parts) {
        public Result {
            parts = List.copyOf(parts);
        }

        /** No partial sum masquerading as the requested total. Overflow is a hard error. */
        public OptionalLong exactTotal() {
            if (parts.isEmpty() || parts.stream().anyMatch(p -> p.status() != Status.VERIFIED)) {
                return OptionalLong.empty();
            }
            long total = 0;
            for (Part part : parts) {
                total = Math.addExact(total, part.value().orElseThrow());
            }
            return OptionalLong.of(total);
        }
    }

    /** Split a validated trend window. The caller owns its trend limit, separate from Request. */
    public static List<Slice> slices(Scope scope, Instant fromExclusive, Instant toInclusive) {
        Objects.requireNonNull(scope);
        if (!fromExclusive.isBefore(toInclusive)) {
            throw new IllegalArgumentException("Expected a positive trend window");
        }
        List<Slice> slices = new ArrayList<>();
        Instant start = fromExclusive;
        while (start.isBefore(toInclusive)) {
            Instant midnight = start.truncatedTo(ChronoUnit.DAYS).plus(1, ChronoUnit.DAYS);
            Instant end = midnight.isBefore(toInclusive) ? midnight : toInclusive;
            slices.add(new Slice(scope, start, end));
            start = end;
        }
        return List.copyOf(slices);
    }

    public static Result read(Request request, Set<String> authorizedSystems, Instant now, Source source) {
        if (!authorizedSystems.contains(request.scope().systemKey())) {
            throw new SecurityException("System outside authorized scope");
        }
        if (request.toInclusive().isAfter(now)) {
            throw new IllegalArgumentException("History ends in the future");
        }
        Instant today = now.truncatedTo(ChronoUnit.DAYS);
        List<Slice> slices = slices(request.scope(), request.fromExclusive(), request.toInclusive());
        List<String> revisions = slices.stream().map(source::revision).toList();
        List<Part> parts = new ArrayList<>();
        for (int i = 0; i < slices.size(); i++) {
            parts.add(select(request, slices.get(i), today, revisions.get(i), source));
        }
        for (int i = 0; i < slices.size(); i++) {
            Slice slice = slices.get(i);
            if (parts.get(i).status() != Status.WAITING
                    && !Objects.equals(revisions.get(i), source.revision(slice))) {
                parts.set(i, gap(slice, parts.get(i).kind(), Status.STALE));
            }
        }
        return new Result(parts);
    }

    private static Part select(Request request, Slice slice, Instant today, String revision, Source source) {
        if (blank(revision)) {
            return gap(slice, Kind.DETAIL, Status.UNVERSIONED);
        }
        boolean closedDay = !slice.toInclusive().isAfter(today)
                && slice.fromExclusive().plus(1, ChronoUnit.DAYS).equals(slice.toInclusive());
        Part daily = null;
        if (closedDay && !request.minutePrecision()) {
            daily = evaluate(request, slice, Kind.DAILY, revision, source);
            if (daily.status() == Status.VERIFIED || daily.status() == Status.WAITING) {
                return daily;
            }
        }
        Part detail = evaluate(request, slice, Kind.DETAIL, revision, source);
        if (detail.status() != Status.MISSING) {
            return detail;
        }
        if (daily != null && daily.status() != Status.MISSING) {
            return daily;
        }
        return request.minutePrecision() ? gap(slice, Kind.DETAIL, Status.MISSING_MINUTES) : detail;
    }

    private static Part evaluate(Request request, Slice slice, Kind kind, String revision, Source source) {
        Optional<Reading> loaded = source.load(slice, kind);
        if (loaded.isEmpty()) {
            return gap(slice, kind, Status.MISSING);
        }
        Reading row = loaded.get();
        if (!slice.equals(row.slice()) || kind != row.kind()) {
            throw new IllegalStateException("Source did not honor requested scope, bounds or grain");
        }
        if (row.status() == Status.WAITING) {
            return gap(slice, kind, Status.WAITING);
        }
        if (blank(row.version()) || blank(row.revision())) {
            return gap(slice, kind, Status.UNVERSIONED);
        }
        if (!request.version().equals(row.version())) {
            return gap(slice, kind, Status.WRONG_VERSION);
        }
        if (!revision.equals(row.revision())) {
            return gap(slice, kind, Status.STALE);
        }
        if (row.status() != Status.VERIFIED) {
            return gap(slice, kind, row.status());
        }
        if (request.needsPredecessor() && !row.predecessorVerified()) {
            return gap(slice, kind, Status.MISSING_PREDECESSOR);
        }
        if (request.minutePrecision() && !row.minuteVerified()) {
            return gap(slice, kind, Status.MISSING_MINUTES);
        }
        if (row.value() < 0) {
            return gap(slice, kind, Status.INVALID_COUNT);
        }
        return new Part(slice, kind, Status.VERIFIED, OptionalLong.of(row.value()));
    }

    private static Part gap(Slice slice, Kind kind, Status status) {
        return new Part(slice, kind, status, OptionalLong.empty());
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
