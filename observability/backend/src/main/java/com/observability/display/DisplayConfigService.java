package com.observability.display;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.model.DisplayConfigRecord;
import com.observability.repository.DisplayConfigRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.LinkedHashSet;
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
                .map(this::read)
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
            if (DisplayFormula.BUSINESS_COMPLETION.equals(metricId)) {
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
