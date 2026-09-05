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
        boolean changed = false;
        List<DisplayConfigDocument.ZoneSpec> zones = new ArrayList<>();
        for (var zone : doc.dashboard().zones()) {
            if ("C".equals(zone.id()) && needsSemanticQualityMigration(zone)) {
                zones.add(factoryC);
                changed = true;
            } else if ("E".equals(zone.id()) && needsKnowledgeZoneMigration(zone)) {
                zones.add(factoryE);
                changed = true;
            } else {
                zones.add(zone);
            }
        }
        if (!changed) {
            return doc;
        }
        return new DisplayConfigDocument(
                doc.schemaVersion(),
                doc.version() + 1,
                new DisplayConfigDocument.DashboardSpec(zones),
                doc.monitor());
    }

    private static boolean needsSemanticQualityMigration(DisplayConfigDocument.ZoneSpec zone) {
        List<String> titles = cardTitles(zone);
        return titles.equals(List.of("用户反馈"))
                || titles.contains("意图识别准确率");
    }

    private static boolean needsKnowledgeZoneMigration(DisplayConfigDocument.ZoneSpec zone) {
        return cardTitles(zone).equals(List.of("向量检索耗时", "Rerank 耗时", "RAG 无有效检索"));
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
