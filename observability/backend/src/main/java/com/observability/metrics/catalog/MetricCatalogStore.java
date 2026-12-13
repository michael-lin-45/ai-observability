package com.observability.metrics.catalog;

import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.model.MetricCatalogEntryRecord;
import com.observability.model.MetricCatalogVersionRecord;
import com.observability.repository.MetricCatalogEntryRepository;
import com.observability.repository.MetricCatalogImportJobRepository;
import com.observability.repository.MetricCatalogVersionRepository;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.ArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
public class MetricCatalogStore {

    private static final Pattern VERSION_NUMBER = Pattern.compile("\\d+");

    private final MetricCatalogVersionRepository versions;
    private final MetricCatalogEntryRepository entries;
    @SuppressWarnings("unused")
    private final MetricCatalogImportJobRepository imports;
    private final ObjectMapper objectMapper;
    private final BackendMetricCatalog embeddedCatalog;
    private final Clock clock;
    private final String embeddedBaselineVersion;
    private final String embeddedBaselineSourceSha256;
    private final List<MetricCatalogDocument> embeddedBaselineDocuments;
    private final String embeddedBaselineContentSha256;

    @Autowired
    public MetricCatalogStore(
            MetricCatalogVersionRepository versions,
            MetricCatalogEntryRepository entries,
            MetricCatalogImportJobRepository imports,
            ObjectMapper objectMapper,
            BackendMetricCatalog embeddedCatalog) {
        this(versions, entries, imports, objectMapper, embeddedCatalog, Clock.systemUTC());
    }

    public MetricCatalogStore(
            MetricCatalogVersionRepository versions,
            MetricCatalogEntryRepository entries,
            MetricCatalogImportJobRepository imports,
            ObjectMapper objectMapper,
            BackendMetricCatalog embeddedCatalog,
            Clock clock) {
        this.versions = versions;
        this.entries = entries;
        this.imports = imports;
        this.objectMapper = objectMapper.copy()
                .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
                .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);
        this.embeddedCatalog = embeddedCatalog;
        this.clock = clock;
        // Capture the classpath YAML baseline before the runtime snapshot can be
        // replaced by the database ACTIVE version during application startup.
        this.embeddedBaselineVersion = embeddedCatalog.catalogVersion();
        this.embeddedBaselineSourceSha256 = embeddedCatalog.sourceSha256();
        this.embeddedBaselineDocuments = List.copyOf(embeddedCatalog.listCatalog().stream()
                .map(entry -> MetricCatalogDocument.fromEntry(entry, this.objectMapper))
                .toList());
        this.embeddedBaselineContentSha256 = contentSha256(embeddedBaselineDocuments);
    }

    @Transactional
    public void initializeIfEmpty() {
        if (versions.count() > 0) {
            return;
        }
        List<MetricCatalogDocument> documents = embeddedCatalog.listCatalog().stream()
                .map(entry -> MetricCatalogDocument.fromEntry(entry, objectMapper))
                .toList();
        Instant now = clock.instant();
        MetricCatalogVersionRecord active = version(
                embeddedCatalog.catalogVersion(), "ACTIVE", "BOOTSTRAP_YAML",
                embeddedCatalog.sourceSha256(), null, documents, now);
        saveEntries(active.getId(), documents);
        MetricCatalogVersionRecord draft = version(
                embeddedCatalog.catalogVersion() + "-draft", "DRAFT", "MANUAL",
                embeddedCatalog.sourceSha256(), active.getId(), documents, now);
        saveEntries(draft.getId(), documents);
    }

    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void initializeRuntimeCatalog() {
        initializeIfEmpty();
        MetricCatalogVersionRecord active = versions.findByState("ACTIVE")
                .orElseThrow(() -> new IllegalStateException("Active metric catalog version is missing"));

        // 管理页面可能已经发布了比代码内嵌 YAML 更新的版本。重启时必须从 H2
        // 恢复运行时快照，否则“页面 ACTIVE”和查询实际使用的目录会再次分裂。
        // DB 中存在 ACTIVE 时，DB 是唯一运行时真值；嵌入 YAML 只作为基线诊断，
        // 不再按版本号自动提升或覆盖数据库历史。
        List<MetricCatalogDocument> documents = listAll(active.getId());
        embeddedCatalog.replaceSnapshot(embeddedCatalog.prepareSnapshot(
                active.getVersionCode(), active.getSourceSha256(),
                contentSha256(documents), documents));
    }

    List<MetricCatalogDocument> shippedBaselineDocuments() {
        return embeddedBaselineDocuments;
    }

    @Transactional(readOnly = true)
    public CatalogBaselineStatus baselineStatus() {
        Optional<MetricCatalogVersionRecord> activeOptional = versions.findByState("ACTIVE");
        if (activeOptional.isEmpty()) {
            return new CatalogBaselineStatus(
                    "UNINITIALIZED", embeddedBaselineVersion, null,
                    embeddedBaselineSourceSha256, null,
                    embeddedBaselineContentSha256, null,
                    "UNINITIALIZED", "UNINITIALIZED", List.of());
        }
        MetricCatalogVersionRecord active = activeOptional.get();
        List<MetricCatalogDocument> activeDocuments = listAll(active.getId());
        String activeContentSha256 = contentSha256(activeDocuments);
        // 设计 75 §5.3：内容状态改按「归一化后**残留**差异」判定——表示差异（无序集合顺序、
        // 空值哨兵）归一等价，键存在性与真实值变化保留。不再直接用字节级 SHA 相等性，否则
        // 空值哨兵差异会让该状态结构性恒非 MATCH、信息量为零。contentSha256 仍照常返回，
        // 供版本审计对照（算法与 contentHashVersion=2 保持不变，见设计 75 §5.1）。
        MetricCatalogContentDiff.ContentDiffReport contentDiff =
                MetricCatalogContentDiff.compare(embeddedBaselineDocuments, activeDocuments);
        boolean contentMatches = contentDiff.residualEmpty();
        int versionComparison = compareCatalogVersions(
                embeddedBaselineVersion, active.getVersionCode());
        String contentStatus = statusFor(contentMatches, versionComparison);
        List<MetricCatalogReleaseGate.TechnicalChange> baselineDrift =
                MetricCatalogReleaseGate.technicalChanges(embeddedBaselineDocuments, activeDocuments);
        String technicalStatus = statusFor(baselineDrift.isEmpty(), versionComparison);
        // 设计 75 §3：headline `status` 由**技术状态**推导（机器可读面只暴露可行动信号），
        // 不再取内容状态——后者恒亮且不可行动，制造了设计 38 本想避免的发布恐慌。
        return new CatalogBaselineStatus(
                technicalStatus, embeddedBaselineVersion, active.getVersionCode(),
                embeddedBaselineSourceSha256, active.getSourceSha256(),
                embeddedBaselineContentSha256, activeContentSha256,
                contentStatus, technicalStatus, baselineDrift, contentDiff);
    }

    private static String statusFor(boolean matches, int versionComparison) {
        return matches
                ? "MATCH"
                : versionComparison > 0
                ? "EMBEDDED_AHEAD"
                : versionComparison < 0
                ? "DB_AHEAD"
                : "DIVERGED";
    }

    static int compareCatalogVersions(String left, String right) {
        List<Integer> leftParts = versionNumbers(left);
        List<Integer> rightParts = versionNumbers(right);
        int size = Math.max(leftParts.size(), rightParts.size());
        for (int index = 0; index < size; index++) {
            int leftValue = index < leftParts.size() ? leftParts.get(index) : 0;
            int rightValue = index < rightParts.size() ? rightParts.get(index) : 0;
            int compared = Integer.compare(leftValue, rightValue);
            if (compared != 0) return compared;
        }
        return 0;
    }

    private static List<Integer> versionNumbers(String version) {
        List<Integer> numbers = new ArrayList<>();
        Matcher matcher = VERSION_NUMBER.matcher(version == null ? "" : version);
        while (matcher.find()) {
            numbers.add(Integer.parseInt(matcher.group()));
        }
        return numbers;
    }

    @Transactional(readOnly = true)
    public VersionSnapshot activeVersion() {
        return snapshot(versions.findByState("ACTIVE")
                .orElseThrow(() -> new IllegalStateException("Active metric catalog version is missing")));
    }

    @Transactional(readOnly = true)
    public VersionSnapshot draftVersion() {
        return snapshot(versions.findByState("DRAFT")
                .orElseThrow(() -> new IllegalStateException("Draft metric catalog version is missing")));
    }

    VersionSnapshot draftVersionForPublication() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            return snapshot(draftForUpdate());
        }
        return draftVersion();
    }

    @Transactional(readOnly = true)
    public List<MetricCatalogDocument> listAll(Long versionId) {
        return entries.findByVersionIdOrderByMetricIdAsc(versionId).stream()
                .map(record -> MetricCatalogDocument.fromRecord(record, objectMapper))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<VersionSnapshot> listVersions() {
        return versions.findAll().stream()
                .sorted(Comparator.comparing(MetricCatalogVersionRecord::getCreatedAt).reversed()
                        .thenComparing(MetricCatalogVersionRecord::getId).reversed())
                .map(MetricCatalogStore::snapshot)
                .toList();
    }

    @Transactional(readOnly = true)
    public VersionSnapshot version(Long versionId) {
        return snapshot(versions.findById(versionId)
                .orElseThrow(() -> new CatalogValidationException(
                        "unknown metric catalog version: " + versionId)));
    }

    @Transactional(readOnly = true)
    public Optional<MetricCatalogDocument> find(Long versionId, String metricId) {
        return entries.findByVersionIdAndMetricId(versionId, metricId)
                .map(record -> MetricCatalogDocument.fromRecord(record, objectMapper));
    }

    @Transactional
    public VersionSnapshot replaceDraft(
            List<MetricCatalogDocument> documents,
            long expectedRevision) {
        return replaceDraftInternal(expectedRevision, documents, false, null, null);
    }

    @Transactional
    public VersionSnapshot resetDraft(long expectedRevision) {
        VersionSnapshot active = activeVersion();
        return replaceDraftInternal(
                expectedRevision, listAll(active.id()), true, active.sourceSha256(), "MANUAL");
    }

    @Transactional
    public VersionSnapshot syncDraftFromBaseline(long expectedRevision) {
        return replaceDraftInternal(
                expectedRevision, embeddedBaselineDocuments, true,
                embeddedBaselineSourceSha256, "BASELINE_SYNC");
    }

    private VersionSnapshot replaceDraftInternal(
            long expectedRevision,
            List<MetricCatalogDocument> documents,
            boolean updateSourceMetadata,
            String sourceSha256,
            String sourceType) {
        MetricCatalogVersionRecord draft = draftForUpdate();
        if (draft.getRevision() != expectedRevision) {
            throw new CatalogRevisionConflictException(expectedRevision, draft.getRevision());
        }
        entries.deleteByVersionId(draft.getId());
        entries.flush();
        saveEntries(draft.getId(), documents);
        if (updateSourceMetadata) {
            draft.setSourceSha256(sourceSha256);
            draft.setSourceType(sourceType);
        }
        draft.setRevision(draft.getRevision() + 1);
        draft.setRowCount(documents.size());
        draft.setContentSha256(contentSha256(documents));
        draft.setContentHashVersion(MetricCatalogSemantics.CURRENT_HASH_VERSION);
        versions.save(draft);
        return snapshot(draft);
    }

    @Transactional(readOnly = true)
    public String nextVersionCode() {
        VersionSnapshot active = activeVersion();
        VersionSnapshot draft = draftVersion();
        return resolveNextVersionCode(
                active.versionCode(), draft.sourceSha256(), draft.sourceType());
    }

    @Transactional
    public PublishStoreResult publishDraft(
            long expectedRevision,
            String changeSummary) {
        MetricCatalogVersionRecord active = versions.findByState("ACTIVE")
                .orElseThrow(() -> new IllegalStateException("Active metric catalog version is missing"));
        MetricCatalogVersionRecord draft = draftForUpdate();
        if (draft.getRevision() != expectedRevision) {
            throw new CatalogRevisionConflictException(expectedRevision, draft.getRevision());
        }
        List<MetricCatalogDocument> documents = listAll(draft.getId());
        Instant now = clock.instant();
        String versionCode = resolveNextVersionCode(
                active.getVersionCode(), draft.getSourceSha256(), draft.getSourceType());

        active.setState("ARCHIVED");
        versions.save(active);
        draft.setVersionCode(versionCode);
        draft.setState("ACTIVE");
        draft.setSourceType("BASELINE_SYNC".equals(draft.getSourceType()) ? "BASELINE_SYNC" : "MANUAL");
        draft.setPublishedBy("admin");
        draft.setPublishedAt(now);
        draft.setChangeSummary(changeSummary);
        versions.save(draft);

        MetricCatalogVersionRecord nextDraft = version(
                versionCode + "-draft", "DRAFT", "MANUAL",
                draft.getSourceSha256(), draft.getId(), documents, now);
        saveEntries(nextDraft.getId(), documents);
        return new PublishStoreResult(snapshot(draft), snapshot(nextDraft), documents);
    }

    private String resolveNextVersionCode(
            String activeVersionCode,
            String draftSourceSha256,
            String draftSourceType) {
        String candidate = incrementVersion(activeVersionCode);
        boolean syncedFromBaseline = Objects.equals(draftSourceSha256, embeddedBaselineSourceSha256)
                || "BASELINE_SYNC".equals(draftSourceType);
        if (syncedFromBaseline
                && compareCatalogVersions(embeddedBaselineVersion, candidate) > 0) {
            candidate = embeddedBaselineVersion;
        }
        Set<String> existingCodes = versions.findAll().stream()
                .map(MetricCatalogVersionRecord::getVersionCode)
                .collect(Collectors.toSet());
        while (existingCodes.contains(candidate) || existingCodes.contains(candidate + "-draft")) {
            candidate = incrementVersion(candidate);
        }
        return candidate;
    }

    private MetricCatalogVersionRecord draftForUpdate() {
        return versions.findDraftForUpdate()
                .orElseThrow(() -> new IllegalStateException("Draft metric catalog version is missing"));
    }

    public String contentSha256(List<MetricCatalogDocument> documents) {
        try {
            List<MetricCatalogDocument> ordered = documents.stream()
                    .sorted(Comparator.comparing(MetricCatalogDocument::metricId))
                    .toList();
            byte[] canonical = MetricCatalogSemantics.canonicalJson(ordered)
                    .getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(canonical));
        } catch (Exception exception) {
            throw new IllegalStateException("Failed to hash metric catalog content", exception);
        }
    }

    private MetricCatalogVersionRecord version(
            String versionCode,
            String state,
            String sourceType,
            String sourceSha256,
            Long baseVersionId,
            List<MetricCatalogDocument> documents,
            Instant now) {
        MetricCatalogVersionRecord record = new MetricCatalogVersionRecord();
        record.setVersionCode(versionCode);
        record.setState(state);
        record.setSourceType(sourceType);
        record.setSourceSha256(sourceSha256);
        record.setContentSha256(contentSha256(documents));
        record.setContentHashVersion(MetricCatalogSemantics.CURRENT_HASH_VERSION);
        record.setBaseVersionId(baseVersionId);
        record.setRowCount(documents.size());
        record.setRevision(0L);
        record.setCreatedBy("admin");
        record.setCreatedAt(now);
        return versions.save(record);
    }

    private void saveEntries(Long versionId, List<MetricCatalogDocument> documents) {
        List<MetricCatalogEntryRecord> records = documents.stream()
                .map(document -> document.toRecord(versionId, objectMapper))
                .toList();
        entries.saveAll(records);
    }

    private static VersionSnapshot snapshot(MetricCatalogVersionRecord record) {
        return new VersionSnapshot(
                record.getId(), record.getVersionCode(), record.getState(),
                record.getSourceType(), record.getSourceSha256(), record.getContentSha256(),
                record.getBaseVersionId(), record.getRowCount(), record.getRevision(),
                record.getCreatedAt(), record.getPublishedAt(), record.getChangeSummary(),
                record.getContentHashVersion() == null ? 1 : record.getContentHashVersion());
    }

    private static String incrementVersion(String current) {
        int dot = current.lastIndexOf('.');
        if (dot > 0) {
            try {
                return current.substring(0, dot + 1)
                        + (Integer.parseInt(current.substring(dot + 1)) + 1);
            } catch (NumberFormatException ignored) {
                // Fall through to an explicit first revision suffix.
            }
        }
        return current + ".1";
    }

    public record PublishStoreResult(
            VersionSnapshot active,
            VersionSnapshot draft,
            List<MetricCatalogDocument> documents) {
        public PublishStoreResult {
            documents = List.copyOf(documents);
        }
    }

    public record CatalogBaselineStatus(
            String status,
            String embeddedVersion,
            String activeVersion,
            String embeddedSourceSha256,
            String activeSourceSha256,
            String embeddedContentSha256,
            String activeContentSha256,
            String baselineContentStatus,
            String baselineTechnicalStatus,
            List<MetricCatalogReleaseGate.TechnicalChange> baselineDrift,
            int contentDriftRawCount,
            int contentDriftCount,
            Map<String, Integer> contentDriftByNature,
            List<MetricCatalogContentDiff.ContentChange> contentDriftTopN) {

        public CatalogBaselineStatus {
            baselineDrift = baselineDrift == null ? List.of() : List.copyOf(baselineDrift);
            contentDriftByNature = contentDriftByNature == null
                    ? Map.of()
                    : java.util.Collections.unmodifiableMap(
                            new java.util.LinkedHashMap<>(contentDriftByNature));
            contentDriftTopN = contentDriftTopN == null ? List.of() : List.copyOf(contentDriftTopN);
        }

        /** 设计 75：由诊断报告一次性填充内容差异四项明细。 */
        public CatalogBaselineStatus(
                String status,
                String embeddedVersion,
                String activeVersion,
                String embeddedSourceSha256,
                String activeSourceSha256,
                String embeddedContentSha256,
                String activeContentSha256,
                String baselineContentStatus,
                String baselineTechnicalStatus,
                List<MetricCatalogReleaseGate.TechnicalChange> baselineDrift,
                MetricCatalogContentDiff.ContentDiffReport contentDiff) {
            this(status, embeddedVersion, activeVersion, embeddedSourceSha256, activeSourceSha256,
                    embeddedContentSha256, activeContentSha256, baselineContentStatus,
                    baselineTechnicalStatus, baselineDrift,
                    rawCountOf(contentDiff), residualCountOf(contentDiff),
                    byNatureOf(contentDiff), topNOf(contentDiff));
        }

        /** 保留旧 10 参构造器：内容差异明细缺省为空，不改变既有调用方与测试契约。 */
        public CatalogBaselineStatus(
                String status,
                String embeddedVersion,
                String activeVersion,
                String embeddedSourceSha256,
                String activeSourceSha256,
                String embeddedContentSha256,
                String activeContentSha256,
                String baselineContentStatus,
                String baselineTechnicalStatus,
                List<MetricCatalogReleaseGate.TechnicalChange> baselineDrift) {
            this(status, embeddedVersion, activeVersion, embeddedSourceSha256, activeSourceSha256,
                    embeddedContentSha256, activeContentSha256, baselineContentStatus,
                    baselineTechnicalStatus, baselineDrift, null);
        }

        /** 保留旧 7 参构造器（未初始化等场景）。 */
        public CatalogBaselineStatus(
                String status,
                String embeddedVersion,
                String activeVersion,
                String embeddedSourceSha256,
                String activeSourceSha256,
                String embeddedContentSha256,
                String activeContentSha256) {
            this(status, embeddedVersion, activeVersion, embeddedSourceSha256, activeSourceSha256,
                    embeddedContentSha256, activeContentSha256, status, status, List.of());
        }

        public int baselineDriftCount() {
            return baselineDrift.size();
        }

        private static int rawCountOf(MetricCatalogContentDiff.ContentDiffReport report) {
            return report == null ? 0 : report.rawCount();
        }

        private static int residualCountOf(MetricCatalogContentDiff.ContentDiffReport report) {
            return report == null ? 0 : report.residualCount();
        }

        private static Map<String, Integer> byNatureOf(MetricCatalogContentDiff.ContentDiffReport report) {
            return report == null ? Map.of() : report.byNature();
        }

        private static List<MetricCatalogContentDiff.ContentChange> topNOf(
                MetricCatalogContentDiff.ContentDiffReport report) {
            return report == null ? List.of() : report.topN();
        }
    }

    public record VersionSnapshot(
            Long id,
            String versionCode,
            String state,
            String sourceType,
            String sourceSha256,
            String contentSha256,
            Long baseVersionId,
            Integer rowCount,
            Long revision,
            Instant createdAt,
            Instant publishedAt,
            String changeSummary,
            Integer contentHashVersion) {
        public VersionSnapshot(
                Long id,
                String versionCode,
                String state,
                String sourceType,
                String sourceSha256,
                String contentSha256,
                Long baseVersionId,
                Integer rowCount,
                Long revision,
                Instant createdAt,
                Instant publishedAt,
                String changeSummary) {
            this(id, versionCode, state, sourceType, sourceSha256, contentSha256, baseVersionId,
                    rowCount, revision, createdAt, publishedAt, changeSummary, 1);
        }
    }
}
