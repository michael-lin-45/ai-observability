package com.observability.service;

import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.MetricAggregationTemporality;
import com.observability.metrics.MetricDataStatus;
import com.observability.metrics.MetricIngestPort;
import com.observability.metrics.MetricObservation;
import com.observability.model.BusinessEvent;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Projects only directly observable event facts into governed metric facts. */
@Component
public class BusinessEventMetricProjector {

    private static final String SOURCE = "frontend-business-event";
    private static final List<Double> RUN_001_BOUNDS = List.of(
            5d, 10d, 25d, 50d, 100d, 200d, 500d,
            1_000d, 2_000d, 5_000d, 10_000d, 30_000d, 60_000d);

    private final MetricIngestPort metricIngestPort;
    private final BackendMetricCatalog catalog;

    public BusinessEventMetricProjector(MetricIngestPort metricIngestPort,
                                        BackendMetricCatalog catalog) {
        this.metricIngestPort = metricIngestPort;
        this.catalog = catalog;
    }

    public void project(BusinessEvent event) {
        if (event == null || event.getEventType() == null) {
            return;
        }
        switch (event.getEventType()) {
            case "mbank_page_view" -> ingestCounter("USG-002", event, pageTags(event));
            case "mbank_question_submit" -> {
                // The two banks emit USG-003 at admission. These rows link that turn to its Demo visit.
                if (!"demo-accepted-turn".equals(event.getSource())) {
                    ingestCounter("USG-003", event, questionTags(event));
                }
            }
            case "mbank_suggestion_click" -> ingestCounter("BUS-007", event, suggestionTags(event));
            case "mbank_turn_client_timing" -> ingestClientTiming(event);
            // UV, active users, retention, conversion, and effective handoff require
            // distinct-count/denominator/downstream evidence and stay event-only here.
            default -> {
            }
        }
    }

    private void ingestCounter(String metricId,
                               BusinessEvent event,
                               Map<String, String> candidateTags) {
        BackendMetricCatalog.MetricDescriptor descriptor = catalog.describe(metricId);
        Instant observedAt = observedAt(event);
        MetricObservation observation = MetricObservation.createRaw(
                metricId,
                descriptor.canonicalName(),
                observedAt,
                observedAt,
                "raw",
                1.0,
                null,
                null,
                null,
                null,
                null,
                List.of(),
                List.of(),
                governedTags(descriptor, candidateTags),
                descriptor.instrument(),
                MetricAggregationTemporality.DELTA,
                SOURCE,
                MetricDataStatus.FRESH,
                observedAt);
        if (event.getSystemKey() != null && !event.getSystemKey().isBlank()) {
            observation = observation.withSystemKey(event.getSystemKey());
        }
        metricIngestPort.ingest(observation.withSourceIdentity(sourceIdentity(event)));
    }

    private void ingestClientTiming(BusinessEvent event) {
        if (event.getDurationMs() == null) {
            return;
        }
        ingestClientTimingMetric("RUN-001", event);
        // The current mobile event is explicitly a text-chat terminal timing event.
        // RUN-025 must use this client boundary and must never reuse server RUN-002.
        ingestClientTimingMetric("RUN-025", event);
    }

    private void ingestClientTimingMetric(String metricId, BusinessEvent event) {
        BackendMetricCatalog.MetricDescriptor descriptor = catalog.describe(metricId);
        Instant observedAt = observedAt(event);
        double duration = event.getDurationMs().doubleValue();
        MetricObservation observation = MetricObservation.createRaw(
                metricId,
                descriptor.canonicalName(),
                observedAt,
                observedAt,
                "raw",
                null,
                1.0,
                duration,
                null,
                null,
                null,
                histogramBucket(duration, RUN_001_BOUNDS),
                RUN_001_BOUNDS,
                governedTags(descriptor, timingTags(event)),
                descriptor.instrument(),
                MetricAggregationTemporality.DELTA,
                SOURCE,
                MetricDataStatus.FRESH,
                observedAt);
        if (event.getSystemKey() != null && !event.getSystemKey().isBlank()) {
            observation = observation.withSystemKey(event.getSystemKey());
        }
        metricIngestPort.ingest(observation.withSourceIdentity(sourceIdentity(event)));
    }

    private static List<Long> histogramBucket(double value, List<Double> bounds) {
        List<Long> counts = new ArrayList<>(java.util.Collections.nCopies(bounds.size() + 1, 0L));
        int bucket = 0;
        while (bucket < bounds.size() && value > bounds.get(bucket)) {
            bucket++;
        }
        counts.set(bucket, 1L);
        return List.copyOf(counts);
    }

    private static Map<String, String> pageTags(BusinessEvent event) {
        Map<String, String> tags = baseTags(event);
        tags.put("platform", "mobile-web");
        return tags;
    }

    private static Map<String, String> questionTags(BusinessEvent event) {
        Map<String, String> tags = baseTags(event);
        tags.put("modality", "text");
        return tags;
    }

    private static Map<String, String> cardTags(BusinessEvent event) {
        Map<String, String> tags = baseTags(event);
        put(tags, "business_type", event.getCardType());
        put(tags, "card_type", event.getCardType());
        return tags;
    }

    private static Map<String, String> suggestionTags(BusinessEvent event) {
        Map<String, String> tags = baseTags(event);
        put(tags, "business_type", event.getSuggestionId());
        put(tags, "position", event.getPosition() == null ? null : String.valueOf(event.getPosition()));
        return tags;
    }

    private static Map<String, String> timingTags(BusinessEvent event) {
        Map<String, String> tags = baseTags(event);
        tags.put("modality", "text");
        put(tags, "endpoint", event.getEndpoint());
        put(tags, "app_version", event.getAppVersion());
        put(tags, "result", event.getResult());
        return tags;
    }

    private static Map<String, String> baseTags(BusinessEvent event) {
        Map<String, String> tags = new LinkedHashMap<>();
        put(tags, "agent_id", event.getAgent());
        put(tags, "channel", event.getChannel());
        return tags;
    }

    private static Map<String, String> governedTags(
            BackendMetricCatalog.MetricDescriptor descriptor,
            Map<String, String> candidates) {
        Map<String, String> tags = new LinkedHashMap<>(descriptor.fixedTags());
        candidates.forEach((key, value) -> {
            if (descriptor.allowedTags().contains(key)) {
                put(tags, key, value);
            }
        });
        return Map.copyOf(tags);
    }

    private static void put(Map<String, String> tags, String key, String value) {
        if (value != null && !value.isBlank()) {
            tags.put(key, value.trim());
        }
    }

    private static Instant observedAt(BusinessEvent event) {
        return event.getCreatedAt() == null ? Instant.now() : event.getCreatedAt();
    }

    private static String sourceIdentity(BusinessEvent event) {
        if (event.getEventId() != null && !event.getEventId().isBlank()) {
            return "business-event:" + event.getEventId().trim();
        }
        if (event.getId() != null) {
            return "business-event-row:" + event.getId();
        }
        throw new IllegalArgumentException("Persisted business event identity is required");
    }
}
