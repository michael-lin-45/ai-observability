package com.observability.metrics;

import com.observability.model.MetricFact;
import com.observability.repository.MetricFactRepository;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.*;

/**
 * Reuse only append-only fact payloads, never authorization decisions or aggregated results.
 * Each hit still reads the authoritative ordered membership under the current scope. A new
 * id (including a late arrival) forces a full read. Retention and sliding windows drop ids.
 */
@Component
final class MetricFactWindowReader {
    private record Key(String metric, List<String> systems) {}
    private record Entry(Map<Long, MetricFact> rows, long weight) {}
    private static final long LIMIT = 64L * 1024 * 1024;
    private final Map<Key, Entry> recent = new LinkedHashMap<>(32, .75f, true);
    private final MetricFactRepository repository;
    private long weight;

    MetricFactWindowReader(MetricFactRepository repository) {
        this.repository = repository;
    }

    List<MetricFact> read(String metric, List<String> systems, Instant from, Instant to) {
        if (systems.isEmpty()) return List.of();
        Key key = new Key(metric, List.copyOf(systems));
        Entry cached;
        synchronized (recent) { cached = recent.get(key); }
        if (cached != null) {
            List<Long> ids = repository.scopedWindowIds(metric, systems, from, to);
            List<MetricFact> rows = new ArrayList<>(ids.size());
            for (Long id : ids) {
                MetricFact row = cached.rows().get(id);
                if (row == null) break;
                rows.add(row);
            }
            if (rows.size() == ids.size()) return rows;
        }
        List<MetricFact> rows = repository.findByMetricIdAndSystemKeyInAndWindowEndBetweenOrderByWindowEndAsc(
                metric, systems, from, to);
        if (rows.size() >= 32) remember(key, rows);
        return rows;
    }

    private void remember(Key key, List<MetricFact> rows) {
        long bytes = 0;
        Map<Long, MetricFact> index = new HashMap<>();
        for (MetricFact row : rows) {
            bytes += 1024L + 2L * (length(row.getTagsJson()) + length(row.getBucketCountsJson())
                    + length(row.getExplicitBoundsJson()));
            if (bytes > LIMIT / 2 || row.getId() == null || !key.metric().equals(row.getMetricId())
                    || !key.systems().contains(row.getSystemKey())) return;
            index.put(row.getId(), row);
        }
        synchronized (recent) {
            Entry previous = recent.put(key, new Entry(index, bytes));
            weight += bytes - (previous == null ? 0 : previous.weight());
            var entries = recent.values().iterator();
            while (weight > LIMIT || recent.size() > 128) {
                weight -= entries.next().weight();
                entries.remove();
            }
        }
    }

    private static int length(String text) { return text == null ? 0 : text.length(); }
}
