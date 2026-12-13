package com.observability.metrics.catalog;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.display.DisplayFormula;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.model.DisplayConfigRecord;
import com.observability.repository.AlertRuleRepository;
import com.observability.repository.DisplayConfigRepository;
import com.observability.repository.MetricFactRepository;
import com.observability.service.AlertCatalogSyncService;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;

@Service
public class MetricDictionaryService {

    private final MetricCatalogStore store;
    private final MetricCatalogValidator validator;
    private final MetricFactRepository facts;
    private final AlertRuleRepository alerts;
    private final DisplayConfigRepository displays;
    private final ObjectMapper objectMapper;
    private final BackendMetricCatalog catalog;
    private final MetricCatalogReleaseGate releaseGate;
    private TransactionOperations publicationTransactions = TransactionOperations.withoutTransaction();
    @Autowired(required = false)
    private AlertCatalogSyncService alertCatalogSyncService;

    @Autowired
    void configurePublicationTransactions(PlatformTransactionManager transactionManager) {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        publicationTransactions = template;
    }

    public MetricDictionaryService(
            MetricCatalogStore store,
            MetricCatalogValidator validator,
            MetricFactRepository facts,
            AlertRuleRepository alerts,
            DisplayConfigRepository displays,
            ObjectMapper objectMapper) {
        this(store, validator, facts, alerts, displays, objectMapper,
                new BackendMetricCatalog(), new MetricCatalogReleaseGate());
    }

    /** Kept for focused tests and small embedders that provide the runtime catalog explicitly. */
    public MetricDictionaryService(
            MetricCatalogStore store,
            MetricCatalogValidator validator,
            MetricFactRepository facts,
            AlertRuleRepository alerts,
            DisplayConfigRepository displays,
            ObjectMapper objectMapper,
            BackendMetricCatalog catalog) {
        this(store, validator, facts, alerts, displays, objectMapper,
                catalog, new MetricCatalogReleaseGate());
    }

    @Autowired
    public MetricDictionaryService(
            MetricCatalogStore store,
            MetricCatalogValidator validator,
            MetricFactRepository facts,
            AlertRuleRepository alerts,
            DisplayConfigRepository displays,
            ObjectMapper objectMapper,
            BackendMetricCatalog catalog,
            MetricCatalogReleaseGate releaseGate) {
        this.store = store;
        this.validator = validator;
        this.facts = facts;
        this.alerts = alerts;
        this.displays = displays;
        this.objectMapper = objectMapper;
        this.catalog = catalog;
        this.releaseGate = releaseGate;
    }

    @Transactional(readOnly = true)
    public PageResult listDraft(CatalogEntryQuery query) {
        List<MetricCatalogDocument> filtered = store.listAll(store.draftVersion().id()).stream()
                .filter(query::matches)
                .toList();
        int from = Math.min(filtered.size(), query.page() * query.size());
        int to = Math.min(filtered.size(), from + query.size());
        return new PageResult(filtered.subList(from, to), filtered.size(), query.page(), query.size());
    }

    @Transactional(readOnly = true)
    public MetricCatalogDocument getDraft(String metricId) {
        return store.find(store.draftVersion().id(), metricId)
                .orElseThrow(() -> new CatalogValidationException("unknown metricId: " + metricId));
    }

    @Transactional
    public MetricCatalogDocument createDraft(
            MetricCatalogDocument incoming,
            long expectedRevision) {
        MetricCatalogStore.VersionSnapshot draft = store.draftVersion();
        requireRevision(expectedRevision, draft.revision());
        if (store.find(draft.id(), incoming.metricId()).isPresent()) {
            throw new CatalogValidationException("duplicate metricId: " + incoming.metricId());
        }
        String status = blank(incoming.implementationStatus())
                ? "WAITING_SOURCE" : incoming.implementationStatus();
        MetricCatalogDocument created = normalize(incoming, incoming.metricId(), status);
        List<MetricCatalogDocument> candidate = new ArrayList<>(store.listAll(draft.id()));
        candidate.add(created);
        validateOrThrow(candidate);
        store.replaceDraft(candidate, expectedRevision);
        return created;
    }

    @Transactional
    public MetricCatalogDocument updateDraft(
            String metricId,
            MetricCatalogDocument incoming,
            long expectedRevision) {
        MetricCatalogStore.VersionSnapshot draft = store.draftVersion();
        requireRevision(expectedRevision, draft.revision());
        if (!metricId.equals(incoming.metricId())) {
            throw new CatalogValidationException("metricId is immutable");
        }
        List<MetricCatalogDocument> candidate = new ArrayList<>(store.listAll(draft.id()));
        int index = indexOf(candidate, metricId);
        MetricCatalogDocument updated = normalize(
                incoming, metricId, incoming.implementationStatus());
        candidate.set(index, updated);
        validateOrThrow(candidate);
        store.replaceDraft(candidate, expectedRevision);
        return updated;
    }

    @Transactional
    public void deleteDraft(String metricId, long expectedRevision) {
        MetricCatalogStore.VersionSnapshot draft = store.draftVersion();
        requireRevision(expectedRevision, draft.revision());
        if (facts.existsByMetricId(metricId)) {
            throw new CatalogValidationException(metricId + " is referenced by metric_fact");
        }
        if (alerts.existsByMetricIdAndEnabledTrue(metricId)) {
            throw new CatalogValidationException(metricId + " is referenced by an enabled alert rule");
        }
        if (displayReferences(metricId)) {
            throw new CatalogValidationException(metricId + " is referenced by display_config");
        }
        List<MetricCatalogDocument> candidate = new ArrayList<>(store.listAll(draft.id()));
        int index = indexOf(candidate, metricId);
        candidate.remove(index);
        validateOrThrow(candidate);
        store.replaceDraft(candidate, expectedRevision);
    }

    @Transactional(readOnly = true)
    public MetricCatalogValidator.CatalogValidationReport validateDraft() {
        MetricCatalogStore.VersionSnapshot draft = store.draftVersion();
        return validator.validate(store.listAll(draft.id()));
    }

    @Transactional(readOnly = true)
    public MetricCatalogReleaseGate.ReleaseCheck releaseCheck() {
        MetricCatalogStore.VersionSnapshot active = store.activeVersion();
        MetricCatalogStore.VersionSnapshot draft = store.draftVersion();
        List<MetricCatalogDocument> draftRows = store.listAll(draft.id());
        MetricCatalogReleaseGate.ReleaseCheck check = releaseGate
                .check(store.listAll(active.id()), draftRows, store.shippedBaselineDocuments())
                .withBaseline(store.baselineStatus());
        // D-1 defect A: a draft that fails completeness validation can never be published,
        // so release-check must fold in the validator verdict instead of reporting READY
        // purely from the ACTIVE→DRAFT technical diff (which is empty when both sides omit
        // the same required field). Keep the record shape and the frontend contract.
        var report = validator.validate(draftRows);
        if (report.valid()) {
            return check;
        }
        List<MetricCatalogReleaseGate.TechnicalChange> changes = new ArrayList<>(check.changes());
        report.errors().stream().limit(8).forEach(issue -> changes.add(
                new MetricCatalogReleaseGate.TechnicalChange(
                        issue.metricId() == null || issue.metricId().isBlank() ? "<catalog>" : issue.metricId(),
                        issue.field() == null || issue.field().isBlank() ? "validation" : issue.field(),
                        "<invalid>",
                        issue.message())));
        var first = report.errors().get(0);
        String identifier = (first.metricId() == null || first.metricId().isBlank() ? "<catalog>" : first.metricId())
                + "." + (first.field() == null || first.field().isBlank() ? "validation" : first.field());
        String message = "草稿存在 " + report.errors().size() + " 项校验错误，发布前必须先修正（首个："
                + identifier + " — " + first.message() + "）";
        return new MetricCatalogReleaseGate.ReleaseCheck(
                MetricCatalogReleaseGate.REQUIRES_DEPLOYMENT,
                check.technicalFields(),
                changes,
                message,
                check.baselineContentStatus(),
                check.baselineTechnicalStatus(),
                check.baselineDrift(),
                check.contentDriftRawCount(),
                check.contentDriftCount(),
                check.contentDriftByNature(),
                check.contentDriftTopN());
    }

    @Transactional(readOnly = true)
    public Map<String, Map<String, Long>> facets() {
        List<MetricCatalogDocument> rows = store.listAll(store.draftVersion().id());
        Map<String, Map<String, Long>> result = new LinkedHashMap<>();
        result.put("dimension", counts(rows, MetricCatalogDocument::dimension));
        result.put("subDimension", counts(rows, MetricCatalogDocument::subDimension));
        result.put("dataSource", counts(rows, MetricCatalogDocument::dataSource));
        result.put("implementationMethod", counts(rows, MetricCatalogDocument::implementationMethod));
        result.put("businessPriority", counts(rows, MetricCatalogDocument::businessPriority));
        result.put("implementationPriority", counts(rows, MetricCatalogDocument::implementationPriority));
        result.put("implementationStatus", counts(rows, MetricCatalogDocument::implementationStatus));
        return Map.copyOf(result);
    }

    @Transactional
    public MetricCatalogStore.VersionSnapshot resetDraft(long expectedRevision) {
        requireRevision(expectedRevision, store.draftVersion().revision());
        return store.resetDraft(expectedRevision);
    }

    @Transactional
    public MetricCatalogStore.VersionSnapshot syncDraftToBaseline(long expectedRevision) {
        requireRevision(expectedRevision, store.draftVersion().revision());
        validateOrThrow(store.shippedBaselineDocuments());
        return store.syncDraftFromBaseline(expectedRevision);
    }

    public PublishResult publishDraft(String changeSummary, long expectedRevision) {
        return catalog.withExclusivePublication(() -> {
            PendingPublication published = publicationTransactions.execute(transaction ->
                    writePublication(changeSummary, expectedRevision));
            catalog.replaceSnapshot(published.snapshot());
            return published.result();
        });
    }

    private PendingPublication writePublication(String changeSummary, long expectedRevision) {
        MetricCatalogStore.VersionSnapshot draft = store.draftVersionForPublication();
        requireRevision(expectedRevision, draft.revision());
        List<MetricCatalogDocument> documents = store.listAll(draft.id());
        MetricCatalogValidator.CatalogValidationReport report = validator.validate(documents);
        if (!report.valid()) {
            throw new CatalogValidationException(report);
        }
        validateDisplayReferences(documents);
        releaseGate.requireReady(releaseCheck());
        MetricCatalogStore.PublishStoreResult stored = store.publishDraft(
                expectedRevision, changeSummary == null ? "" : changeSummary.trim());
        BackendMetricCatalog.PreparedSnapshot prepared = catalog.prepareSnapshot(
                stored.active().versionCode(), stored.active().sourceSha256(),
                stored.active().contentSha256(), stored.documents());
        AlertCatalogSyncService.SyncResult alertSync = alertCatalogSyncService == null
                ? null : alertCatalogSyncService.syncPublication(prepared.envelope());
        return new PendingPublication(prepared, new PublishResult(stored.active(), stored.draft(), report.warnings(), alertSync));
    }

    private record PendingPublication(BackendMetricCatalog.PreparedSnapshot snapshot, PublishResult result) {}

    private void validateDisplayReferences(List<MetricCatalogDocument> candidate) {
        Set<String> candidateIds = candidate.stream()
                .map(MetricCatalogDocument::metricId)
                .collect(java.util.stream.Collectors.toSet());
        MetricCatalogStore.VersionSnapshot active = store.activeVersion();
        for (MetricCatalogDocument current : store.listAll(active.id())) {
            if (!candidateIds.contains(current.metricId()) && displayReferences(current.metricId())) {
                throw new CatalogValidationException(
                        current.metricId() + " is referenced by display_config");
            }
        }
    }

    @Transactional
    public MetricCatalogStore.VersionSnapshot restoreVersion(
            long versionId,
            long expectedRevision) {
        MetricCatalogStore.VersionSnapshot source = store.version(versionId);
        if (!"ARCHIVED".equals(source.state()) && !"ACTIVE".equals(source.state())) {
            throw new CatalogValidationException("only ACTIVE or ARCHIVED versions can be restored");
        }
        List<MetricCatalogDocument> documents = store.listAll(source.id());
        MetricCatalogValidator.CatalogValidationReport report = validator.validate(documents);
        if (!report.valid()) {
            throw new CatalogValidationException(report);
        }
        return store.replaceDraft(documents, expectedRevision);
    }

    private void validateOrThrow(List<MetricCatalogDocument> candidate) {
        MetricCatalogValidator.CatalogValidationReport report = validator.validate(candidate);
        if (!report.valid()) {
            throw new CatalogValidationException(report);
        }
    }

    private MetricCatalogDocument normalize(
            MetricCatalogDocument incoming,
            String metricId,
            String status) {
        Map<String, Object> payload = new LinkedHashMap<>(incoming.payload());
        payload.put("metricId", metricId);
        payload.put("canonicalMetricId", metricId);
        payload.put("dimension", incoming.dimension());
        payload.put("subDimension", incoming.subDimension());
        payload.put("dataSource", incoming.dataSource());
        payload.put("implementationMethod", incoming.implementationMethod());
        payload.put("collection", incoming.collection());
        payload.put("businessPriority", incoming.businessPriority());
        payload.put("implementationPriority", incoming.implementationPriority());
        payload.put("status", status);
        payload.put("displayName", incoming.displayName());
        return new MetricCatalogDocument(
                metricId, incoming.dimension(), incoming.subDimension(), incoming.dataSource(),
                incoming.implementationMethod(), incoming.collection(), incoming.businessPriority(), incoming.implementationPriority(),
                status, incoming.displayName(), payload);
    }

    private boolean displayReferences(String metricId) {
        for (DisplayConfigRecord record : displays.findAll()) {
            try {
                if (references(objectMapper.readTree(record.getPayloadJson()), null, metricId)) {
                    return true;
                }
            } catch (Exception exception) {
                throw new IllegalStateException("invalid display configuration", exception);
            }
        }
        return false;
    }

    private boolean references(JsonNode node, String fieldName, String metricId) {
        if (node == null) {
            return false;
        }
        if (node.isTextual()) {
            String value = node.textValue();
            if (metricId.equals(value)) {
                return true;
            }
            if ("expr".equals(fieldName)) {
                return DisplayFormula.metricIds(value).contains(metricId);
            }
            return false;
        }
        if (node.isArray()) {
            for (JsonNode child : node) {
                if (references(child, fieldName, metricId)) {
                    return true;
                }
            }
        } else if (node.isObject()) {
            var fields = node.fields();
            while (fields.hasNext()) {
                var field = fields.next();
                if (references(field.getValue(), field.getKey(), metricId)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static int indexOf(List<MetricCatalogDocument> rows, String metricId) {
        for (int index = 0; index < rows.size(); index++) {
            if (rows.get(index).metricId().equals(metricId)) {
                return index;
            }
        }
        throw new CatalogValidationException("unknown metricId: " + metricId);
    }

    private static void requireRevision(long expected, long actual) {
        if (expected != actual) {
            throw new CatalogRevisionConflictException(expected, actual);
        }
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static Map<String, Long> counts(
            List<MetricCatalogDocument> rows,
            Function<MetricCatalogDocument, String> extractor) {
        Map<String, Long> result = new TreeMap<>();
        for (MetricCatalogDocument row : rows) {
            String value = extractor.apply(row);
            if (value != null && !value.isBlank()) {
                result.merge(value, 1L, Long::sum);
            }
        }
        return Map.copyOf(result);
    }

    public record PageResult(
            List<MetricCatalogDocument> items,
            long total,
            int page,
            int size) {
        public PageResult {
            items = List.copyOf(items);
        }
    }

    public record PublishResult(
            MetricCatalogStore.VersionSnapshot active,
            MetricCatalogStore.VersionSnapshot draft,
            List<MetricCatalogValidator.CatalogValidationIssue> warnings,
            AlertCatalogSyncService.SyncResult alertSync) {
        public PublishResult {
            warnings = List.copyOf(warnings);
        }
    }
}
