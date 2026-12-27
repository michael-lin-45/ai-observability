package com.observability.display;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.model.DisplayConfigRecord;
import com.observability.repository.DisplayConfigRepository;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Service
public class DisplayConfigService {

    public static final long SINGLETON_ID = 1L;
    private static final String DEFAULT_DASHBOARD_RESOURCE = "display-config/default-dashboard.json";
    private static final Set<String> RECENTLY_PROMOTED_METRICS = Set.of(
            "QLT-023", "QLT-027", "BUS-002", "BUS-003", "BUS-008", "BUS-009",
            "BUS-012", "BUS-017", "BUS-018", "RUN-024");

    private final DisplayConfigRepository repository;
    private final BackendMetricCatalog catalog;
    private final ObjectMapper objectMapper;
    private final DisplayConfigDocument.DashboardSpec defaultDashboard;

    public DisplayConfigService(
            DisplayConfigRepository repository,
            BackendMetricCatalog catalog,
            ObjectMapper objectMapper) {
        this.repository = repository;
        this.catalog = catalog;
        this.objectMapper = objectMapper;
        this.defaultDashboard = readDefaultDashboard();
    }

    @Transactional
    public DisplayConfigDocument getOrCreate() {
        return repository.findByIdForUpdate(SINGLETON_ID)
                .map(this::readAndMigrate)
                .orElseGet(this::persistDefault);
    }

    @Transactional
    public DisplayConfigDocument save(DisplayConfigDocument incoming) {
        validate(incoming);
        DisplayConfigRecord record = repository.findByIdForUpdate(SINGLETON_ID).orElseGet(DisplayConfigRecord::new);
        if (incoming.version() != (record.getVersion() == null ? 0 : record.getVersion())) {
            throw new DisplayConfigConflictException();
        }
        if (record.getPayloadJson() != null) {
            DisplayConfigDocument previous = read(record);
            if (previous.schemaVersion() == 2 && incoming.schemaVersion() != 2) {
                throw new IllegalArgumentException("schema downgrade requires explicit v2 migration review");
            }
            if (previous.schemaVersion() == 1 && incoming.schemaVersion() == 2 && record.getLegacyPayloadJson() == null) {
                record.setLegacyPayloadJson(record.getPayloadJson());
            }
        }
        int nextVersion = record.getVersion() == null ? 1 : record.getVersion() + 1;
        DisplayConfigDocument stored = new DisplayConfigDocument(
                incoming.schemaVersion(),
                nextVersion,
                incoming.dashboard(),
                incoming.monitor());
        boolean creating = record.getId() == null;
        record.setId(SINGLETON_ID);
        record.setPayloadJson(write(stored));
        record.setVersion(nextVersion);
        record.setUpdatedAt(Instant.now());
        if (creating) {
            if (!repository.insertIfAbsent(record)) {
                throw new DisplayConfigConflictException();
            }
        } else {
            repository.save(record);
        }
        return stored;
    }

    public void validate(DisplayConfigDocument document) {
        if (document == null || document.dashboard() == null) {
            throw new IllegalArgumentException("dashboard required");
        }
        if (document.schemaVersion() != 1 && document.schemaVersion() != 2) {
            throw new IllegalArgumentException("unsupported display schema");
        }
        Set<String> ids = new LinkedHashSet<>();
        Set<String> zoneIds = new LinkedHashSet<>();
        Set<String> cardIds = new LinkedHashSet<>();
        for (var zone : document.dashboard().zones()) {
            if (zone.id() == null || zone.id().isBlank()) {
                throw new IllegalArgumentException("zone id required");
            }
            if (!zoneIds.add(zone.id())) {
                throw new IllegalArgumentException("duplicate zone id");
            }
            if (document.schemaVersion() == 2) {
                validateNames(zone.nameI18n(), true);
            }
            for (var card : zone.cards()) {
                if (card.id() == null || card.id().isBlank() || !cardIds.add(card.id())) {
                    throw new IllegalArgumentException("missing or duplicate card id");
                }
                if (document.schemaVersion() == 2) {
                    validateV2Card(card);
                }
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
            try {
                if (catalog.describe(metricId) == null) {
                    throw new IllegalArgumentException();
                }
            } catch (IllegalArgumentException exception) {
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

    private static void validateNames(java.util.Map<String, String> names, boolean required) {
        for (String language : List.of("zh-CN", "en-US")) {
            if (names == null || !names.containsKey(language) || names.get(language) == null
                    || (required && names.get(language).isBlank())) {
                throw new IllegalArgumentException("both zh-CN and en-US names required");
            }
        }
    }

    private static void validateV2Card(DisplayConfigDocument.CardSpec card) {
        if (card.primary() == null) {
            throw new IllegalArgumentException("primary metric required");
        }
        if (card.title() != null && !card.title().isBlank() && card.primary().label() != null
                && !card.primary().label().isBlank() && !card.title().trim().equals(card.primary().label().trim())
                && !Boolean.TRUE.equals(card.legacyNamingResolved())) {
            throw new IllegalArgumentException("legacy names must be explicitly resolved: " + card.id());
        }
        List<DisplayConfigDocument.ExprSpec> slots = new ArrayList<>();
        slots.add(card.primary());
        slots.addAll(card.secondary());
        Set<String> expressions = new LinkedHashSet<>();
        for (var slot : slots) {
            validateNames(slot == null ? null : slot.alias(), false);
            if (slot.expr() == null || slot.expr().isBlank()) {
                throw new IllegalArgumentException("expression required");
            }
            var metricIds = DisplayFormula.metricIds(slot.expr());
            if (metricIds.isEmpty() || metricIds.stream().anyMatch(
                    id -> id.startsWith("COCKPIT.") && !id.equals("COCKPIT.BUSINESS_COMPLETION"))) {
                throw new IllegalArgumentException("expression must reference known metrics");
            }
            String key = slot.expr().replaceAll("\\s", "").toUpperCase(java.util.Locale.ROOT);
            if (!expressions.add(key)) {
                throw new IllegalArgumentException("duplicate expression: " + key);
            }
        }
    }

    private DisplayConfigDocument readAndMigrate(DisplayConfigRecord record) {
        DisplayConfigDocument current = read(record);
        if (current.schemaVersion() >= 2) {
            return current;
        }
        DisplayConfigDocument legacyDefault = DefaultDisplayConfigFactory.create(catalog);
        DisplayConfigDocument migrated = current.dashboard().equals(legacyDefault.dashboard())
                ? new DisplayConfigDocument(2, current.version() + 1, defaultDashboard, current.monitor())
                : migrateRecommendedCockpit(current, legacyDefault);
        if (migrated == current) {
            return current;
        }
        if (migrated.schemaVersion() == 2 && record.getLegacyPayloadJson() == null) {
            record.setLegacyPayloadJson(record.getPayloadJson());
        }
        record.setPayloadJson(write(migrated));
        record.setVersion(migrated.version());
        record.setUpdatedAt(Instant.now());
        repository.save(record);
        return migrated;
    }

    private DisplayConfigDocument migrateRecommendedCockpit(DisplayConfigDocument doc, DisplayConfigDocument def) {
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
        var legacyDefault = DefaultDisplayConfigFactory.create(catalog);
        var def = new DisplayConfigDocument(2, 1, defaultDashboard, legacyDefault.monitor());
        validate(def);
        DisplayConfigRecord record = new DisplayConfigRecord();
        record.setId(SINGLETON_ID);
        record.setPayloadJson(write(def));
        record.setVersion(def.version());
        record.setUpdatedAt(Instant.now());
        if (repository.insertIfAbsent(record)) {
            return def;
        }
        return repository.findByIdForUpdate(SINGLETON_ID)
                .map(this::readAndMigrate)
                .orElseThrow(() -> new IllegalStateException("display config missing after concurrent insert"));
    }

    private DisplayConfigDocument.DashboardSpec readDefaultDashboard() {
        try (var input = new ClassPathResource(DEFAULT_DASHBOARD_RESOURCE).getInputStream()) {
            return objectMapper.readValue(input, DisplayConfigDocument.DashboardSpec.class);
        } catch (IOException ex) {
            throw new IllegalStateException("cannot load default dashboard: " + DEFAULT_DASHBOARD_RESOURCE, ex);
        }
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
