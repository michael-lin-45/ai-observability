package com.observability.metrics;

import com.observability.model.MetricFact;
import com.observability.repository.MetricFactRepository;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.List;
import java.util.stream.LongStream;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class SqlMetricQueryWindowTest {
    @Test void membershipIsRecheckedAndNeverSharedAcrossScopes() {
        var repo = mock(MetricFactRepository.class);
        var reader = new MetricFactWindowReader(repo);
        var a = List.of("a");
        var b = List.of("b");
        Instant start = Instant.EPOCH, end = start.plusSeconds(100);
        List<MetricFact> rows = LongStream.range(1, 34).mapToObj(id -> {
            var fact = new MetricFact();
            fact.setId(id);
            fact.setSystemKey("a");
            fact.setMetricId("m");
            return fact;
        }).toList();
        when(repo.findByMetricIdAndSystemKeyInAndWindowEndBetweenOrderByWindowEndAsc("m", a, start, end))
                .thenReturn(rows.subList(0, 32)).thenReturn(rows);
        when(repo.scopedWindowIds("m", a, start, end)).thenReturn(List.of(2L, 3L)).thenReturn(List.of(33L));
        assertThat(reader.read("m", List.of(), start, end)).isEmpty();
        verifyNoInteractions(repo);
        assertThat(reader.read("m", a, start, end)).hasSize(32);
        assertThat(reader.read("m", b, start, end)).isEmpty();
        assertThat(reader.read("m", a, start, end)).containsExactly(rows.get(1), rows.get(2));
        assertThat(reader.read("m", a, start, end)).hasSize(33);
        verify(repo, times(2)).scopedWindowIds("m", a, start, end);
    }
}
