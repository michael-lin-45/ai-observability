package com.observability.controller;

import com.observability.dto.ApiResponse;
import com.observability.dto.MetricDictionaryDtos.DictionaryEntriesResponse;
import com.observability.dto.MetricDictionaryDtos.EntryMutation;
import com.observability.dto.MetricDictionaryDtos.ImportCommitRequest;
import com.observability.dto.MetricDictionaryDtos.RevisionRequest;
import com.observability.dto.MetricDictionaryDtos.PublishRequest;
import com.observability.dto.MetricDictionaryDtos.RestoreRequest;
import com.observability.metrics.catalog.CatalogEntryQuery;
import com.observability.metrics.catalog.CatalogRevisionConflictException;
import com.observability.metrics.catalog.CatalogValidationException;
import com.observability.metrics.catalog.ExpiredImportJobException;
import com.observability.metrics.catalog.MetricCatalogStore;
import com.observability.metrics.catalog.MetricDictionaryService;
import com.observability.metrics.catalog.MetricDictionaryWorkbookService;
import com.observability.metrics.catalog.TechnicalContractChangeException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/metric-dictionary")
public class MetricDictionaryController {

    private static final MediaType XLSX = MediaType.parseMediaType(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    private final MetricDictionaryService dictionary;
    private final MetricDictionaryWorkbookService workbooks;
    private final MetricCatalogStore store;

    public MetricDictionaryController(
            MetricDictionaryService dictionary,
            MetricDictionaryWorkbookService workbooks,
            MetricCatalogStore store) {
        this.dictionary = dictionary;
        this.workbooks = workbooks;
        this.store = store;
    }

    @GetMapping("/versions")
    @PreAuthorize("hasAuthority('OBS_METRIC_DICT_READ')")
    public ApiResponse<?> versions() {
        return ApiResponse.ok(store.listVersions());
    }

    @GetMapping("/entries")
    @PreAuthorize("hasAuthority('OBS_METRIC_DICT_READ')")
    public ApiResponse<DictionaryEntriesResponse> entries(
            @RequestParam(required = false) String dimension,
            @RequestParam(required = false) String subDimension,
            @RequestParam(required = false) String dataSource,
            @RequestParam(required = false) String implementationMethod,
            @RequestParam(required = false) String businessPriority,
            @RequestParam(required = false) String implementationPriority,
            @RequestParam(required = false) String implementationStatus,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        CatalogEntryQuery query = query(
                dimension, subDimension, dataSource, implementationMethod,
                businessPriority, implementationPriority, implementationStatus, q, page, size);
        MetricDictionaryService.PageResult result = dictionary.listDraft(query);
        MetricCatalogStore.VersionSnapshot draft = store.draftVersion();
        return ApiResponse.ok(new DictionaryEntriesResponse(
                result.items(), result.total(), result.page(), result.size(), draft.revision(),
                draft.versionCode(), draft.contentSha256(), draft.contentHashVersion()));
    }

    @GetMapping("/facets")
    @PreAuthorize("hasAuthority('OBS_METRIC_DICT_READ')")
    public ApiResponse<?> facets() {
        return ApiResponse.ok(dictionary.facets());
    }

    @PostMapping("/entries")
    @PreAuthorize("hasAuthority('OBS_METRIC_DICT_WRITE')")
    public ApiResponse<?> create(@RequestBody EntryMutation request) {
        return ApiResponse.ok(dictionary.createDraft(request.entry(), request.revision()));
    }

    @PutMapping("/entries/{metricId}")
    @PreAuthorize("hasAuthority('OBS_METRIC_DICT_WRITE')")
    public ApiResponse<?> update(
            @PathVariable String metricId,
            @RequestBody EntryMutation request) {
        return ApiResponse.ok(dictionary.updateDraft(metricId, request.entry(), request.revision()));
    }

    @DeleteMapping("/entries/{metricId}")
    @PreAuthorize("hasAuthority('OBS_METRIC_DICT_WRITE')")
    public ApiResponse<?> delete(
            @PathVariable String metricId,
            @RequestParam long revision) {
        dictionary.deleteDraft(metricId, revision);
        return ApiResponse.ok(Map.of("metricId", metricId));
    }

    @PostMapping("/validate")
    @PreAuthorize("hasAuthority('OBS_METRIC_DICT_WRITE')")
    public ApiResponse<?> validate() {
        return ApiResponse.ok(dictionary.validateDraft());
    }

    @GetMapping("/release-check")
    @PreAuthorize("hasAuthority('OBS_METRIC_DICT_READ')")
    public ApiResponse<?> releaseCheck() {
        return ApiResponse.ok(dictionary.releaseCheck());
    }

    @PostMapping("/reset")
    @PreAuthorize("hasAuthority('OBS_METRIC_DICT_WRITE')")
    public ApiResponse<?> reset(@RequestBody RevisionRequest request) {
        return ApiResponse.ok(dictionary.resetDraft(request.revision()));
    }

    @PostMapping("/publish")
    @PreAuthorize("hasAuthority('OBS_METRIC_DICT_PUBLISH')")
    public ApiResponse<?> publish(@RequestBody PublishRequest request) {
        return ApiResponse.ok(dictionary.publishDraft(
                request.changeSummary(), request.revision()));
    }

    @PostMapping("/restore")
    @PreAuthorize("hasAuthority('OBS_METRIC_DICT_PUBLISH')")
    public ApiResponse<?> restore(@RequestBody RestoreRequest request) {
        return ApiResponse.ok(dictionary.restoreVersion(
                request.versionId(), request.revision()));
    }

    @PostMapping(path = "/import/validate", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAuthority('OBS_METRIC_DICT_WRITE')")
    public ApiResponse<?> validateImport(
            @RequestPart("file") MultipartFile file,
            @RequestParam long revision) throws Exception {
        return ApiResponse.ok(workbooks.validateImport(
                file.getOriginalFilename(), file.getBytes(), revision));
    }

    @PostMapping("/import/{jobId}/commit")
    @PreAuthorize("hasAuthority('OBS_METRIC_DICT_WRITE')")
    public ApiResponse<?> commitImport(
            @PathVariable String jobId,
            @RequestBody ImportCommitRequest request) {
        return ApiResponse.ok(workbooks.commitImport(jobId, request.revision()));
    }

    @GetMapping("/export.xlsx")
    @PreAuthorize("hasAuthority('OBS_METRIC_DICT_READ')")
    public ResponseEntity<byte[]> export(
            @RequestParam(defaultValue = "ACTIVE") String version,
            @RequestParam(required = false) String dimension,
            @RequestParam(required = false) String subDimension,
            @RequestParam(required = false) String dataSource,
            @RequestParam(required = false) String implementationMethod,
            @RequestParam(required = false) String businessPriority,
            @RequestParam(required = false) String implementationPriority,
            @RequestParam(required = false) String implementationStatus,
            @RequestParam(required = false) String q) {
        MetricCatalogStore.VersionSnapshot selected = "DRAFT".equalsIgnoreCase(version)
                ? store.draftVersion() : store.activeVersion();
        CatalogEntryQuery query = query(
                dimension, subDimension, dataSource, implementationMethod,
                businessPriority, implementationPriority, implementationStatus, q, 0, 200);
        byte[] bytes = workbooks.exportXlsx(selected.id(), query);
        String name = "指标字典-" + selected.versionCode() + ".xlsx";
        String encoded = URLEncoder.encode(name, StandardCharsets.UTF_8).replace("+", "%20");
        return ResponseEntity.ok()
                .contentType(XLSX)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename*=UTF-8''" + encoded)
                .body(bytes);
    }

    @ExceptionHandler(CatalogRevisionConflictException.class)
    ResponseEntity<ErrorResponse> revisionConflict(CatalogRevisionConflictException exception) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(new ErrorResponse("CATALOG_REVISION_CONFLICT", exception.getMessage()));
    }

    @ExceptionHandler(TechnicalContractChangeException.class)
    ResponseEntity<ReleaseGateErrorResponse> technicalContractChange(
            TechnicalContractChangeException exception) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(new ReleaseGateErrorResponse(
                        "TECHNICAL_CONTRACT_REQUIRES_DEPLOYMENT",
                        exception.getMessage(), exception.releaseCheck()));
    }

    @ExceptionHandler(CatalogValidationException.class)
    ResponseEntity<ErrorResponse> validationError(CatalogValidationException exception) {
        String message = exception.getMessage();
        return ResponseEntity.badRequest()
                .body(new ErrorResponse(validationCode(message), message));
    }

    @ExceptionHandler(ExpiredImportJobException.class)
    ResponseEntity<ErrorResponse> expiredImport(ExpiredImportJobException exception) {
        return ResponseEntity.status(HttpStatus.GONE)
                .body(new ErrorResponse("IMPORT_JOB_EXPIRED", exception.getMessage()));
    }

    private static CatalogEntryQuery query(
            String dimension,
            String subDimension,
            String dataSource,
            String implementationMethod,
            String businessPriority,
            String implementationPriority,
            String implementationStatus,
            String q,
            int page,
            int size) {
        return new CatalogEntryQuery(
                dimension, subDimension, dataSource, implementationMethod,
                businessPriority, implementationPriority, implementationStatus, q, page, size);
    }

    record ErrorResponse(String code, String message) { }

    record ReleaseGateErrorResponse(
            String code,
            String message,
            Object releaseCheck) { }

    private static String validationCode(String message) {
        if (message == null) {
            return "CATALOG_VALIDATION_FAILED";
        }
        for (String code : new String[]{
                "PARTIAL_SNAPSHOT_NOT_IMPORTABLE", "INVALID_SNAPSHOT_METADATA",
                "INVALID_FIELD_SHAPE", "REQUIRED_FIELD"}) {
            if (message.startsWith(code)) {
                return code;
            }
        }
        return "CATALOG_VALIDATION_FAILED";
    }
}
