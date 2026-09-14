package com.observability.display;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.model.DisplayConfigRecord;
import com.observability.repository.DisplayConfigRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Service
public class DisplayConfigService {

    public static final long SINGLETON_ID = 1L;
    private static final Set<String> RECENTLY_PROMOTED_METRICS = Set.of(
            "QLT-023", "QLT-027", "BUS-002", "BUS-003", "BUS-008", "BUS-009",
            "BUS-012", "BUS-017", "BUS-018", "RUN-024");

    private final DisplayConfigRepository repository;
    private final BackendMetricCatalog catalog;
    private final ObjectMapper objectMapper;

    public DisplayConfigService(
            DisplayConfigRepository repository,
            BackendMetricCatalog catalog,
            ObjectMapper objectMapper) {
        this.repository = repository;
        this.catalog = catalog;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public DisplayConfigDocument getOrCreate() {
        return repository.findById(SINGLETON_ID)
                .map(this::readAndMigrate)
                .orElseGet(this::persistDefault);
    }

    @Transactional
    public DisplayConfigDocument save(DisplayConfigDocument incoming) {
        validate(incoming);
        DisplayConfigRecord record = repository.findById(SINGLETON_ID).orElseGet(DisplayConfigRecord::new);
        int nextVersion = record.getVersion() == null ? 1 : record.getVersion() + 1;
        DisplayConfigDocument stored = new DisplayConfigDocument(
                1,
                nextVersion,
                incoming.dashboard(),
                incoming.monitor());
        record.setId(SINGLETON_ID);
        record.setPayloadJson(write(stored));
        record.setVersion(nextVersion);
        record.setUpdatedAt(Instant.now());
        repository.save(record);
        return stored;
    }

    public void validate(DisplayConfigDocument document) {
        if (document == null || document.dashboard() == null) {
            throw new IllegalArgumentException("dashboard required");
        }
        Set<String> ids = new LinkedHashSet<>();
        for (var zone : document.dashboard().zones()) {
            if (zone.id() == null || zone.id().isBlank()) {
                throw new IllegalArgumentException("zone id required");
            }
            for (var card : zone.cards()) {
                collect(card.primary(), ids);
                if (card.secondary() != null) {
                    card.secondary().forEach(expr -> collect(expr, ids));
                }
            }
        }
        for (String metricId : ids) {
            if (metricId != null && metricId.startsWith("COCKPIT.")) {
                continue;
            }
            if (catalog.describe(metricId) == null) {
                throw new IllegalArgumentException("unknown metric: " + metricId);
            }
        }
        if (document.monitor() != null) {
            for (String hidden : document.monitor().hiddenMetricIds()) {
                if (catalog.describe(hidden) == null) {
                    throw new IllegalArgumentException("unknown hidden metric: " + hidden);
                }
            }
            document.monitor().moduleOrderByDimension().forEach((dimension, modules) ->
                    rejectDuplicates(modules, "duplicate ordered module: "));
            document.monitor().metricOrderByModule().forEach((module, metricIds) -> {
                rejectDuplicates(metricIds, "duplicate ordered metric: ");
                for (String metricId : metricIds) {
                    try {
                        catalog.describe(metricId);
                    } catch (IllegalArgumentException exception) {
                        throw new IllegalArgumentException("unknown ordered metric: " + metricId);
                    }
                }
            });
        }
    }

    private static void rejectDuplicates(List<String> values, String messagePrefix) {
        Set<String> seen = new LinkedHashSet<>();
        for (String value : values) {
            if (!seen.add(value)) {
                throw new IllegalArgumentException(messagePrefix + value);
            }
        }
    }

    private void collect(DisplayConfigDocument.ExprSpec expr, Set<String> ids) {
        if (expr == null || expr.expr() == null || expr.expr().isBlank()) {
            throw new IllegalArgumentException("expression required");
        }
        ids.addAll(DisplayFormula.metricIds(expr.expr()));
    }

    private DisplayConfigDocument readAndMigrate(DisplayConfigRecord record) {
        DisplayConfigDocument current = read(record);
        DisplayConfigDocument migrated = migrateRecommendedCockpit(current);
        if (migrated == current) {
            return current;
        }
        record.setPayloadJson(write(migrated));
        record.setVersion(migrated.version());
        record.setUpdatedAt(Instant.now());
        repository.save(record);
        return migrated;
    }

    DisplayConfigDocument migrateRecommendedCockpit(DisplayConfigDocument doc) {
        DisplayConfigDocument def = DefaultDisplayConfigFactory.create(catalog);
        var factoryC = zone(def, "C");
        var factoryE = zone(def, "E");
        var factoryDiagnosis = zone(def, "diagnosis");
        var factoryD = zone(def, "D");
        boolean changed = false;
        List<DisplayConfigDocument.ZoneSpec> zones = new ArrayList<>();
        for (var zone : doc.dashboard().zones()) {
            if ("diagnosis".equals(zone.id()) && needsDiagnosisMigration(zone)) {
                zones.add(factoryDiagnosis.withHidden(zone.hidden()));
                changed = true;
            } else if ("B".equals(zone.id()) && needsTokenPrimaryMigration(zone)) {
                zones.add(migrateTokenPrimary(zone));
                changed = true;
            } else if ("C".equals(zone.id()) && needsSemanticQualityMigration(zone)) {
                zones.add(factoryC.withHidden(zone.hidden()));
                changed = true;
            } else if ("E".equals(zone.id()) && needsKnowledgeZoneMigration(zone)) {
                zones.add(factoryE.withHidden(zone.hidden()));
                changed = true;
            } else if ("D".equals(zone.id()) && needsBusinessFunnelMigration(zone)) {
                zones.add(factoryD.withHidden(zone.hidden()));
                changed = true;
            } else {
                zones.add(zone);
            }
        }
        List<String> hidden = doc.monitor().hiddenMetricIds();
        boolean legacyAutoHidden = hidden.size() >= 20
                && hidden.stream().anyMatch(RECENTLY_PROMOTED_METRICS::contains);
        List<String> migratedHidden = legacyAutoHidden
                ? hidden.stream().filter(id -> !RECENTLY_PROMOTED_METRICS.contains(id)).toList()
                : hidden;
        boolean monitorChanged = !migratedHidden.equals(hidden);
        if (!changed && !monitorChanged) {
            return doc;
        }
        return new DisplayConfigDocument(
                doc.schemaVersion(),
                doc.version() + 1,
                new DisplayConfigDocument.DashboardSpec(zones),
                new DisplayConfigDocument.MonitorSpec(
                        migratedHidden,
                        doc.monitor().moduleOrderByDimension(),
                        doc.monitor().metricOrderByModule()));
    }

    private static boolean needsDiagnosisMigration(DisplayConfigDocument.ZoneSpec zone) {
        return !zone.cards().isEmpty();
    }

    private static boolean needsTokenPrimaryMigration(DisplayConfigDocument.ZoneSpec zone) {
        return zone.cards().stream().anyMatch(card ->
                "b-token".equals(card.id())
                        && card.primary() != null
                        && ("RUN-011 + RUN-012".equals(card.primary().expr())
                        || isLegacyTotalTokenCard(card)));
    }

    private static DisplayConfigDocument.ZoneSpec migrateTokenPrimary(DisplayConfigDocument.ZoneSpec zone) {
        List<DisplayConfigDocument.CardSpec> cards = zone.cards().stream().map(card -> {
            if (!"b-token".equals(card.id()) || card.primary() == null
                    || (!"RUN-011 + RUN-012".equals(card.primary().expr()) && !isLegacyTotalTokenCard(card))) {
                return card;
            }
            return new DisplayConfigDocument.CardSpec(
                    card.id(),
                    "Token 消耗".equals(card.title()) || card.title() == null || card.title().isBlank()
                            ? "单轮交互平均总Token" : card.title(),
                    card.color(),
                    new DisplayConfigDocument.ExprSpec("RUN-024", "单轮均耗"),
                    List.of(new DisplayConfigDocument.ExprSpec("RUN-014", "周期总量")));
        }).toList();
        return zone.withCards(cards);
    }

    /**
     * Older persisted cockpit versions used RUN-014 as the primary card even
     * though the label/secondary expressions described a per-turn average.
     * Only migrate that unambiguous legacy shape; an arbitrary user card that
     * intentionally shows the period total remains untouched.
     */
    private static boolean isLegacyTotalTokenCard(DisplayConfigDocument.CardSpec card) {
        if (!"RUN-014".equals(card.primary().expr())) {
            return false;
        }
        boolean hasPerTurnLabel = card.primary().label() != null
                && card.primary().label().contains("单轮均耗");
        boolean hasRun024Secondary = card.secondary().stream()
                .anyMatch(expr -> "RUN-024".equals(expr.expr()));
        boolean hasInputOutputSecondary = card.secondary().stream()
                .map(DisplayConfigDocument.ExprSpec::expr)
                .toList()
                .equals(List.of("RUN-011", "RUN-012"));
        return hasPerTurnLabel || hasRun024Secondary || hasInputOutputSecondary;
    }

    private static boolean needsSemanticQualityMigration(DisplayConfigDocument.ZoneSpec zone) {
        List<String> titles = cardTitles(zone);
        return titles.equals(List.of("用户反馈"))
                || titles.contains("意图识别准确率");
    }

    private static boolean needsKnowledgeZoneMigration(DisplayConfigDocument.ZoneSpec zone) {
        return cardTitles(zone).equals(List.of("向量检索耗时", "Rerank 耗时", "RAG 无有效检索"));
    }

    private static boolean needsBusinessFunnelMigration(DisplayConfigDocument.ZoneSpec zone) {
        return zone.cards().stream().anyMatch(card ->
                ("d-complete".equals(card.id()) && card.primary() != null
                        && "COCKPIT.BUSINESS_COMPLETION".equals(card.primary().expr()))
                        || ("d-guide".equals(card.id()) && card.primary() != null
                        && "BUS-007".equals(card.primary().expr())));
    }

    private static List<String> cardTitles(DisplayConfigDocument.ZoneSpec zone) {
        return zone.cards().stream().map(DisplayConfigDocument.CardSpec::title).toList();
    }

    private static DisplayConfigDocument.ZoneSpec zone(DisplayConfigDocument doc, String id) {
        return doc.dashboard().zones().stream()
                .filter(z -> id.equals(z.id()))
                .findFirst()
                .orElseThrow();
    }

    private DisplayConfigDocument persistDefault() {
        DisplayConfigDocument def = DefaultDisplayConfigFactory.create(catalog);
        DisplayConfigRecord record = new DisplayConfigRecord();
        record.setId(SINGLETON_ID);
        record.setPayloadJson(write(def));
        record.setVersion(def.version());
        record.setUpdatedAt(Instant.now());
        repository.save(record);
        return def;
    }

    private DisplayConfigDocument read(DisplayConfigRecord record) {
        try {
            return objectMapper.readValue(record.getPayloadJson(), DisplayConfigDocument.class);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("corrupt display_config", ex);
        }
    }

    private String write(DisplayConfigDocument document) {
        try {
            return objectMapper.writeValueAsString(document);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("cannot serialize display_config", ex);
        }
    }
}
