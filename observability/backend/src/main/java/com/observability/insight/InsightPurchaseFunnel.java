package com.observability.insight;

import com.observability.model.BusinessEvent;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Counts progress of the same trusted product exposure through the demo purchase path. */
final class InsightPurchaseFunnel {
    private static final Duration ORDER_WINDOW = Duration.ofHours(24);

    private InsightPurchaseFunnel() {}

    static Counts count(List<BusinessEvent> events) {
        Map<Exposure, Journey> journeys = new HashMap<>();
        var stages = events.stream().map(event -> new StageEvent(event, stage(event)))
                .filter(item -> item.stage() > 0 && hasIdentity(item.event()))
                .sorted(Comparator.comparing((StageEvent item) -> item.event().getCreatedAt())
                        .thenComparingInt(StageEvent::stage)).toList();
        for (StageEvent item : stages) {
            BusinessEvent event = item.event();
            var exposure = new Exposure(event.getSystemKey(), event.getProducer(), event.getSessionId(),
                    event.getSearchId(), event.getCardId(), event.getExposureId());
            if (item.stage() == 1) {
                journeys.putIfAbsent(exposure, new Journey(event));
                continue;
            }
            Journey journey = journeys.get(exposure);
            if (journey != null) journey.advance(item);
        }
        long clicks = 0, starts = 0, orders = 0;
        for (Journey journey : journeys.values()) {
            if (journey.stage >= 2) clicks++;
            if (journey.stage >= 3) starts++;
            if (journey.stage >= 4) orders++;
        }
        return new Counts(journeys.size(), clicks, starts, orders);
    }

    private static int stage(BusinessEvent event) {
        return switch (event.getEventType()) {
            case "mbank_result_card_impression" -> 1;
            case "mbank_result_card_click" -> "primary_action".equals(event.getActionType()) ? 2 : 0;
            case "mbank_business_flow_started" -> "fund_purchase".equals(event.getBusinessType()) ? 3 : 0;
            case "mbank_business_flow_completed" -> "fund_purchase".equals(event.getBusinessType())
                    && "ACCEPTED".equals(event.getResult()) && present(event.getPurchaseOrderKey()) ? 4 : 0;
            default -> 0;
        };
    }

    private static boolean hasIdentity(BusinessEvent event) {
        return present(event.getEventId()) && event.getCreatedAt() != null
                && present(event.getSystemKey()) && present(event.getProducer()) && present(event.getSessionId())
                && present(event.getSearchId()) && present(event.getCardId()) && present(event.getExposureId())
                && present(event.getFlowId()) && present(event.getProductCode());
    }

    private static boolean present(String value) { return value != null && !value.isBlank(); }

    record Counts(long impressions, long clicks, long started, long accepted) {}
    private record Exposure(String system, String producer, String session, String search, String card, String exposure) {}
    private record StageEvent(BusinessEvent event, int stage) {}

    private static final class Journey {
        private final String flow;
        private final String product;
        private int stage = 1;
        private Instant startedAt;

        Journey(BusinessEvent impression) {
            flow = impression.getFlowId();
            product = impression.getProductCode();
        }

        void advance(StageEvent item) {
            BusinessEvent event = item.event();
            if (item.stage() != stage + 1 || !flow.equals(event.getFlowId()) || !product.equals(event.getProductCode())) return;
            if (item.stage() == 4 && event.getCreatedAt().isAfter(startedAt.plus(ORDER_WINDOW))) return;
            stage = item.stage();
            if (stage == 3) startedAt = event.getCreatedAt();
        }
    }
}
