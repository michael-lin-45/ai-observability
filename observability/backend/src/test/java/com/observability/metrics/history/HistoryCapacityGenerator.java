package com.observability.metrics.history;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/** One request and one matched input/output pair per system per minute, in (start, end]. */
public final class HistoryCapacityGenerator {
    private HistoryCapacityGenerator() {}

    public record Sample(String systemKey, int minute, Instant observedAt,
                         String requestId, long input, long output) {}

    public static Stream<Sample> stream(Instant startExclusive, int minutes) {
        Objects.requireNonNull(startExclusive);
        if (minutes < 1 || !startExclusive.equals(startExclusive.truncatedTo(ChronoUnit.MINUTES))) {
            throw new IllegalArgumentException("Expected a UTC minute boundary and positive minute count");
        }
        return IntStream.rangeClosed(1, minutes).boxed().flatMap(minute -> {
            Instant at = startExclusive.plus(minute, ChronoUnit.MINUTES);
            long input = 1 + minute % 7;
            long output = 1 + minute % 3;
            return Stream.of(new Sample("sys-a", minute, at, "sys-a-" + minute, input, output),
                    new Sample("sys-b", minute, at, "sys-b-" + minute, 2 * input, 2 * output));
        });
    }
}
