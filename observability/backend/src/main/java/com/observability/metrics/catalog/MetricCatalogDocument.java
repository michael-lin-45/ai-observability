package com.observability.metrics.catalog;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.model.MetricCatalogEntryRecord;

import java.util.LinkedHashMap;
import java.util.Collections;
import java.util.Map;

public record MetricCatalogDocument(
        String metricId,
        String dimension,
        String subDimension,
        String dataSource,
        String implementationMethod,
        String collection,
        String businessPriority,
        String implementationPriority,
        String implementationStatus,
        String displayName,
        Map<String, Object> payload) {

    private static final TypeReference<LinkedHashMap<String, Object>> MAP_TYPE = new TypeReference<>() { };

    public MetricCatalogDocument {
        payload = Collections.unmodifiableMap(new LinkedHashMap<>(payload));
    }

    public MetricCatalogDocument(
            String metricId,
            String dimension,
            String subDimension,
            String dataSource,
            String collection,
            String businessPriority,
            String implementationPriority,
            String implementationStatus,
            String displayName,
            Map<String, Object> payload) {
        this(metricId, dimension, subDimension, dataSource, collection, collection,
                businessPriority, implementationPriority, implementationStatus, displayName, payload);
    }

    public static MetricCatalogDocument fromEntry(
            BackendMetricCatalog.MetricCatalogEntry entry,
            ObjectMapper objectMapper) {
        Map<String, Object> fields = objectMapper.convertValue(entry, MAP_TYPE);
        return new MetricCatalogDocument(
                entry.metricId(), entry.dimension(), entry.subDimension(), entry.dataSource(),
                entry.implementationMethod(), entry.collection(), entry.businessPriority().name(),
                entry.implementationPriority().name(), entry.status().name(),
                entry.displayName(), fields);
    }

    public MetricCatalogEntryRecord toRecord(Long versionId, ObjectMapper objectMapper) {
        MetricCatalogEntryRecord record = new MetricCatalogEntryRecord();
        record.setVersionId(versionId);
        record.setMetricId(metricId);
        record.setDimension(dimension);
        record.setSubDimension(subDimension);
        record.setDataSource(dataSource);
        record.setImplementationMethod(implementationMethod);
        record.setCollection(collection);
        record.setBusinessPriority(businessPriority);
        record.setImplementationPriority(implementationPriority);
        record.setImplementationStatus(implementationStatus);
        record.setDisplayName(displayName);
        try {
            record.setPayloadJson(objectMapper.writeValueAsString(payload));
        } catch (Exception exception) {
            throw new IllegalStateException("Failed to serialize metric catalog entry", exception);
        }
        return record;
    }

    public static MetricCatalogDocument fromRecord(
            MetricCatalogEntryRecord record,
            ObjectMapper objectMapper) {
        try {
            Map<String, Object> fields = objectMapper.readValue(record.getPayloadJson(), MAP_TYPE);
            return new MetricCatalogDocument(
                    record.getMetricId(), record.getDimension(), record.getSubDimension(),
                    record.getDataSource(), record.getImplementationMethod(), record.getCollection(),
                    record.getBusinessPriority(),
                    record.getImplementationPriority(), record.getImplementationStatus(),
                    record.getDisplayName(), fields);
        } catch (Exception exception) {
            throw new IllegalStateException("Failed to deserialize metric catalog entry", exception);
        }
    }
}
