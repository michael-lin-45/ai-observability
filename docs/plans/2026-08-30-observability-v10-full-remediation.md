# 0830V10 Observability Full Remediation Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Make the approved 95-item V10 metric dictionary the executable contract across ingestion, storage, query, and UI while closing the reproduced security, lifecycle, data-integrity, routing, schema, and build defects.

**Architecture:** Keep the existing OTel/OTLP technical telemetry and Outbox/Kafka durable event plane. Generate one versioned catalog from a preserved, corrected workbook; expose governed single and batch queries with explicit catalog/data/threshold states; drive the React monitor from that contract. Use `D:\GitHub\mobile-ai-bank-ui` as the real mobile simulator for client/SSE/page/click evidence; external evaluation and core-business completion remain explicit waiting sources rather than fabricated values.

**Tech Stack:** Java 17, Spring Boot, Micrometer/OpenTelemetry, H2/Redis, Prometheus, React 18, Vite 5, Vitest, Playwright, XLSX artifact tooling.

**Spec:** `docs/specs/observability/design/2026-08-30-observability-v10-full-remediation-design.md`

## Global Constraints

- Execute in the current `dev-obs` checkout approved by the user; do not create another worktree.
- Treat `D:\GitHub\mobile-ai-bank-ui` as a second, user-owned dirty checkout. Preserve its existing `src/App.tsx`, `vite.config.ts`, and untracked `src/lib/track.ts` changes; inspect and extend them without reset or overwrite.
- Preserve `docs/specs/AI_Agent可观测指标体系_整合_0830V10.xlsx`; write a clearly suffixed corrected workbook.
- Do not copy, print, log, or reintroduce any credential value previously present in configuration or test output.
- Use `WAITING_SOURCE`, `WAITING_EVALUATION`, `WAITING_EXTERNAL`, `NO_DATA`, or `UNAVAILABLE` when authoritative evidence is absent; never synthesize accuracy, conversion, security, or business-completion values.
- Keep OTel/OTLP for technical telemetry and Outbox/Kafka plus durable storage for replay, business, label, evaluation, and security events.
- Retain `/metrics/realtime`, `/metrics/query`, and existing catalog fields for compatibility; add contracts instead of breaking consumers.
- Run each behavioral change RED → GREEN, then its relevant regression set.
- Keep metric ID, layer, priority, freshness, data plane, classification, and responsibility as separate fields.
- Execution is inline in this task because the user requested continuation and did not request delegation.

---

## File and Responsibility Map

- `src/main/resources/application.yml`: secret-free model configuration and safe observability defaults.
- `src/main/java/com/mobileagent/app/config/ModelConfig.java`: fail-fast model credential validation without value disclosure.
- `src/main/java/com/mobileagent/app/observability/security/RedactingLogFilter.java`: recursive ThrowableProxy leak guard.
- `observability/backend/src/main/java/com/observability/metrics/BoundedJsonAttributes.java`: deterministic valid-JSON projection capped by UTF-8 bytes.
- `tools/observability/MetricCatalogGenerator.java`: V10 workbook-to-YAML generator and schema validator.
- `src/main/resources/observability/metric-catalog-v1.yaml`: generated 95-item executable catalog.
- `src/main/java/com/mobileagent/app/observability/metrics/MetricCatalog*.java`: Agent catalog model and loader.
- `observability/backend/src/main/java/com/observability/metrics/BackendMetricCatalog.java`: backend catalog model, identity migration, and query governance.
- `observability/backend/src/main/java/com/observability/metrics/DerivedMetricEvaluator.java`: catalog-declared ratio/complement derivation.
- `observability/backend/src/main/java/com/observability/controller/MetricsQueryController.java`: compatible single query and bounded batch query.
- `observability/frontend/src/pages/metric-monitor/*`: data loading, formatting, and independent state calculation.
- `src/main/java/com/mobileagent/app/observability/TurnLifecycleMetrics.java`: one JSON/SSE lifecycle implementation.
- `observability/backend/src/main/java/com/observability/config/SchemaInitializer.java`: schema/default-rule initialization only; no implicit business facts.
- `observability/frontend/src/services/businessEvents.js`: idempotent real-event SDK contract; no generated values.
- `D:\GitHub\mobile-ai-bank-ui\src\lib\track.ts`: real client event SDK with stable event IDs and outcome-aware delivery.
- `D:\GitHub\mobile-ai-bank-ui\src\hooks\useChat.ts`: client-side first-response/final-state timing and SSE lifecycle events.
- `D:\GitHub\mobile-ai-bank-ui\src\App.tsx` and interactive components: actual page/card/button call sites, preserving current user edits.
- `src/main/java/com/mobileagent/app/router/domain/DomainRouter.java`: deterministic single-domain routing and last-domain continuity.

---

### Task 1: Remove credential fallbacks and close Throwable log leakage

**Files:**
- Modify: `src/main/resources/application.yml`
- Modify: `src/main/java/com/mobileagent/app/config/ModelConfig.java`
- Modify: `src/main/java/com/mobileagent/app/observability/ObsChatModel.java`
- Modify: `src/main/java/com/mobileagent/app/observability/security/RedactingLogFilter.java`
- Modify: `src/test/java/com/mobileagent/app/observability/config/ObservabilityConfigurationTest.java`
- Modify: `src/test/java/com/mobileagent/app/observability/security/TelemetryRedactionTest.java`
- Create: `src/test/java/com/mobileagent/app/config/ModelConfigCredentialTest.java`
- Create: `src/test/java/com/mobileagent/app/observability/ObsChatModelGovernedContentTest.java`

**Interfaces:**
- Produces: `ModelConfig.requireCredential(String logicalName, String value)` returning the nonblank value or throwing `IllegalStateException("Missing model credential: " + logicalName)`.
- Produces: a bounded `RedactingLogFilter.containsUnsafeThrowable(...)` traversal that checks cause and suppressed chains without serializing the stack.
- Preserves LLM metric recording when optional business tags such as intent are absent.

- [x] **Step 1: Strengthen tests without echoing secret values**

```java
@Test
void modelCredentialPlaceholdersHaveNoNonEmptyFallback() throws IOException {
    String yaml = new ClassPathResource("application.yml")
            .getContentAsString(StandardCharsets.UTF_8);
    assertThat(yaml).doesNotContainPattern("api-key:\\s*\\$\\{[A-Z0-9_]+:[^}]+}");
}

@Test
void governedContentIsDisabledInApplicationDefaults() throws IOException {
    String yaml = new ClassPathResource("application.yml")
            .getContentAsString(StandardCharsets.UTF_8);
    assertThat(yaml).contains("include-prompt: false", "include-completion: false");
}

@Test
void missingCredentialFailsWithLogicalNameOnly() {
    assertThatThrownBy(() -> ModelConfig.requireCredential("models.domain.api-key", " "))
            .hasMessage("Missing model credential: models.domain.api-key");
}
```

Extend `TelemetryRedactionTest` with a nested cause canary and a safe exception assertion. Replace source-string occurrence counts in `manualInstrumentationGatesGovernedContentAndNeverRecordsExceptionMessages` with behavior assertions for default-off governed content plus the existing prohibition on `recordException`.

- [x] **Step 2: Run the security tests and confirm RED**

Run:

```powershell
mvn "-Dtest=ObservabilityConfigurationTest,TelemetryRedactionTest,ModelConfigCredentialTest" test
```

Expected: nonempty fallback, missing helper, and Throwable cause assertions fail; output must not be copied into notes.

- [x] **Step 3: Remove every nonempty API-key fallback and add validation**

Use `${DOMAIN_API_KEY:}`-style empty defaults for all ten model keys. Set `observability.trace.include-prompt` and `include-completion` to `false` in the checked-in application configuration. Route every `ModelConfig` bean method through:

```java
static String requireCredential(String logicalName, String value) {
    if (value == null || value.isBlank()) {
        throw new IllegalStateException("Missing model credential: " + logicalName);
    }
    return value;
}
```

Never include `value` in the exception or log.

- [x] **Step 4: Recursively inspect ThrowableProxy messages**

```java
private boolean containsUnsafeThrowable(IThrowableProxy proxy) {
    for (IThrowableProxy current = proxy; current != null; current = current.getCause()) {
        if (redactionService.containsUnsafeLogPayload(current.getMessage())) {
            return true;
        }
    }
    return false;
}
```

Return `DENY` when either the formatted event message or any throwable message is unsafe; preserve safe framework exceptions.

- [x] **Step 5: Run GREEN and the root observability regression set**

```powershell
mvn "-Dtest=ObservabilityConfigurationTest,TelemetryRedactionTest,ModelConfigCredentialTest,SessionOutboxDispatcherTest" test
```

Expected: all selected tests pass and failure messages contain logical names only.

- [x] **Step 6: Commit the P0 root security fix**

```powershell
git add src/main/resources/application.yml src/main/java/com/mobileagent/app/config/ModelConfig.java src/main/java/com/mobileagent/app/observability/security/RedactingLogFilter.java src/test/java/com/mobileagent/app/observability/config/ObservabilityConfigurationTest.java src/test/java/com/mobileagent/app/observability/security/TelemetryRedactionTest.java src/test/java/com/mobileagent/app/config/ModelConfigCredentialTest.java
git commit -m "fix(security): remove credential fallbacks and redact throwable causes"
```

---

### Task 2: Persist bounded, valid OTLP attribute JSON

**Files:**
- Create: `observability/backend/src/main/java/com/observability/metrics/BoundedJsonAttributes.java`
- Modify: `observability/backend/src/main/java/com/observability/dto/OtlpLogPayload.java`
- Modify: `observability/backend/src/main/java/com/observability/service/OtlpParserService.java`
- Modify: `observability/backend/src/test/java/com/observability/metrics/OtlpLogIngestTest.java`
- Create: `observability/backend/src/test/java/com/observability/metrics/BoundedJsonAttributesTest.java`

**Interfaces:**
- Produces: `String BoundedJsonAttributes.serialize(List<OtlpMetricPayload.Attribute> attributes)`.
- Guarantees: UTF-8 size `<= 8192`, valid JSON object, deterministic key order, and boolean `__truncated__` marker when information is removed.

- [x] **Step 1: Add RED tests for byte limit, JSON validity, escaping, and determinism**

```java
String json = bounded.serialize(attributesWithLargeUnicodeAndQuotes());
assertThat(json.getBytes(StandardCharsets.UTF_8).length).isLessThanOrEqualTo(8192);
JsonNode parsed = objectMapper.readTree(json);
assertThat(parsed.get("__truncated__").asBoolean()).isTrue();
assertThat(bounded.serialize(attributesWithLargeUnicodeAndQuotes())).isEqualTo(json);
```

Update `OtlpLogIngestTest` to parse the saved string instead of checking a loose character limit.

- [x] **Step 2: Run the focused tests and confirm RED**

```powershell
Push-Location observability/backend
mvn "-Dtest=BoundedJsonAttributesTest,OtlpLogIngestTest" test
Pop-Location
```

Expected: utility class is absent and the existing oversized payload exceeds the limit.

- [x] **Step 3: Implement deterministic bounded serialization**

Build a `LinkedHashMap<String,Object>` from nonblank keys, cap each scalar value to 512 Unicode code points, serialize with the injected `ObjectMapper`, stop adding entries before the byte budget, and append `__truncated__: true`. If the marker would exceed the budget, serialize only the marker and safe key summaries. Do not substring the final JSON byte stream.

- [x] **Step 4: Route log ingestion through the utility**

Remove manual JSON concatenation from `OtlpLogPayload.LogRecord`. In `OtlpParserService.parseLogs`, call the utility before assigning `LogEntity.attributes`.

- [x] **Step 5: Run GREEN and backend ingest regressions**

```powershell
Push-Location observability/backend
mvn "-Dtest=BoundedJsonAttributesTest,OtlpLogIngestTest,OtlpMetricIngestTest" test
Pop-Location
```

- [x] **Step 6: Commit the backend P0 fix**

```powershell
git add observability/backend/src/main/java/com/observability/metrics/BoundedJsonAttributes.java observability/backend/src/main/java/com/observability/dto/OtlpLogPayload.java observability/backend/src/main/java/com/observability/service/OtlpParserService.java observability/backend/src/test/java/com/observability/metrics/BoundedJsonAttributesTest.java observability/backend/src/test/java/com/observability/metrics/OtlpLogIngestTest.java
git commit -m "fix(observability): bound OTLP log attribute JSON"
```

---

### Task 3: Produce the corrected workbook and deterministic 95-item catalog

**Files:**
- Preserve: `docs/specs/AI_Agent可观测指标体系_整合_0830V10.xlsx`
- Create: `outputs/01a04bb0-6c48-7783-9834-782bc4e8ebc0/AI_Agent可观测指标体系_整合_0830V10_整改版.xlsx`
- Create: `docs/specs/AI_Agent可观测指标体系_整合_0830V10_整改版.xlsx`
- Modify: `tools/observability/MetricCatalogGenerator.java`
- Replace generated content: `src/main/resources/observability/metric-catalog-v1.yaml`
- Modify: `src/test/java/com/mobileagent/app/observability/metrics/MetricCatalogGeneratorParityTest.java`
- Modify: `src/test/java/com/mobileagent/app/observability/metrics/MetricCatalogContractTest.java`

**Interfaces:**
- Produces catalog `schema_version: "2.0"`, `catalog_version: "2026-08-30.10"`, `metric_count: 95`.
- Source workbook is the suffixed corrected workbook; generated YAML embeds its SHA-256.

**2026-08-30 data-lineage clarification:** D1-D7 provide the authoritative metric rows and
`指标字典` is primarily their formula-driven projection. The generator therefore enumerates and
joins D1-D7 first, verifies that their 95 unique IDs exactly equal the dictionary ID set, and uses
`指标主数据` for shared metadata. The workbook's 16 GOV rows are an existing static exception:
their metadata may fall back to the static dictionary rows, but their D7 classification/tier fields
must remain consistent and are validated by distribution.

- [x] **Step 1: Load spreadsheet dependencies and inspect before edit**

Invoke the spreadsheet skill, load bundled workspace dependencies, render the source workbook, and inspect `指标字典`, `D7_安全观测治理`, and `评估与标注规范`. Call the artifact edit marker once immediately before the first workbook mutation.

- [x] **Step 2: Apply the three approved workbook corrections to a copy**

Use stable metric IDs, not row assumptions:

1. For each D7 ID `GOV-001` through `GOV-016`, copy the corresponding main-dictionary values for `指标分类`, `治理层级`, and `展示层级` into D7 columns B-D; the resulting distribution must be classification `11/3/1/1`, governance `core 10 / diag 5 / derived 1`, display `top KPI 8 / risk child 3 / governance drawer 4 / derived hidden 1`.
2. Replace the safety-evaluation scope text containing `GOV-001~004` with `GOV-001~006、GOV-009、GOV-010、GOV-013~015`.
3. For GOV-007 and GOV-009, remove superseded numeric thresholds from the target text and retain structured status `WAITING_SOURCE`; keep GOV-009's definition as the reviewed true-positive rule contribution rate.

Set the executable implementation state for RUN-001 to `WAITING_EXTERNAL` until a product client supplies real end-to-end events, and QLT-003 to `WAITING_EVALUATION` so online intent confidence cannot masquerade as labeled accuracy. On 2026-08-31 the real mobile client timing source was integrated, so RUN-001 moves to `AVAILABLE`; the D2 definition remains the source contract and needs no formula override.

Save to both listed suffixed paths without changing the original file.

- [x] **Step 3: Add RED catalog tests**

```java
Map<String, Object> yaml = loadGeneratedYaml();
assertThat(yaml.get("metric_count")).isEqualTo(95);
List<Map<String, Object>> metrics = metricRows(yaml);
assertThat(ids(metrics)).contains("USG-003", "GOV-016").hasSize(95);
assertThat(row(metrics, "GOV-012").get("display_name").toString()).contains("SLA");
assertThat(row(metrics, "BUS-019").get("canonical_metric_id")).isEqualTo("BUS-019");
```

Parity test must invoke the generator with `docs/specs/AI_Agent可观测指标体系_整合_0830V10_整改版.xlsx`.

- [x] **Step 4: Run catalog tests and confirm RED**

```powershell
mvn "-Dtest=MetricCatalogGeneratorParityTest,MetricCatalogContractTest" test
```

Expected: generator hardcoded count/version/source/status distribution fails.

- [x] **Step 5: Generalize the generator**

Replace every `84`, old status distribution, old LOW-ID set, old workbook path, and BUS-019 alias special case. Read the 95 authoritative rows from D1-D7, reconcile their ID set with `指标字典`, then join `指标主数据` and the static GOV projection metadata by ID; use header aliases through:

```java
private static String firstValue(Map<String, String> row, String... headers) {
    for (String header : headers) {
        String value = value(row, header);
        if (!value.isBlank()) return value;
    }
    return "";
}
```

Emit classification, governance tier, display tier, target, target status, threshold operator, warning threshold, risk threshold, direction, evidence mode, freshness SLA, label coverage, responsibility domain, derived source IDs/formula/minimum sample count, and legacy canonical names. Fail generation on duplicate IDs, missing dimension rows, invalid canonical IDs, forbidden tags, or unstructured derived metrics declared AVAILABLE.

- [x] **Step 6: Generate YAML and verify parity GREEN**

```powershell
java "-Dfile.encoding=UTF-8" tools/observability/MetricCatalogGenerator.java "docs/specs/AI_Agent可观测指标体系_整合_0830V10_整改版.xlsx" "src/main/resources/observability/metric-catalog-v1.yaml"
mvn "-Dtest=MetricCatalogGeneratorParityTest,MetricCatalogContractTest" test
```

Expected: exactly 95 unique IDs and byte-for-byte parity.

- [x] **Step 7: Render and inspect the corrected workbook**

Validate formulas, error cells, D7 values, evaluation-scope text, and GOV-007/009 target text programmatically. Render the three edited sheets and inspect clipping, widths, merged cells, and styles.

- [x] **Step 8: Commit workbook and generator contract**

```powershell
git add docs/specs/AI_Agent可观测指标体系_整合_0830V10_整改版.xlsx tools/observability/MetricCatalogGenerator.java src/main/resources/observability/metric-catalog-v1.yaml src/test/java/com/mobileagent/app/observability/metrics/MetricCatalogGeneratorParityTest.java src/test/java/com/mobileagent/app/observability/metrics/MetricCatalogContractTest.java
git commit -m "feat(metrics): generate 95-item V10 catalog"
```

---

### Task 4: Align Agent and backend catalog models with V10

**Files:**
- Modify: `src/main/java/com/mobileagent/app/observability/metrics/MetricCatalog.java`
- Modify: `src/main/java/com/mobileagent/app/observability/metrics/MetricCatalogLoader.java`
- Modify: `observability/backend/src/main/java/com/observability/metrics/BackendMetricCatalog.java`
- Modify: `observability/backend/src/test/java/com/observability/metrics/BackendMetricCatalogTest.java`
- Create: `observability/backend/src/test/java/com/observability/metrics/V10MetricCatalogContractTest.java`

**Interfaces:**
- Produces identical `MetricDefinition`/`MetricCatalogEntry` projections for the schema fields emitted in Task 3.
- Produces `Set<String> physicalCanonicalNames(String metricId)` containing the current canonical name plus governed legacy names.

- [x] **Step 1: Add RED schema and D7 projection tests**

```java
assertThat(catalog.listCatalog()).hasSize(95);
var gov016 = catalog.listCatalog().stream()
        .filter(item -> item.metricId().equals("GOV-016"))
        .findFirst().orElseThrow();
assertThat(gov016.classification()).isEqualTo("RUNTIME_AUTHORIZATION_CONTROL");
assertThat(gov016.displayTier()).isEqualTo("TOP_KPI");
assertThat(gov016.dataPlane()).isNotBlank();
```

Add a reflection-free parity assertion that Agent and backend loaders expose the same IDs, canonical IDs, units, statuses, tiers, and source hash.

- [x] **Step 2: Run RED in both modules**

```powershell
mvn "-Dtest=MetricCatalogContractTest" test
Push-Location observability/backend
mvn "-Dtest=BackendMetricCatalogTest,V10MetricCatalogContractTest" test
Pop-Location
```

- [x] **Step 3: Extend models and fail-fast loaders**

Use typed enums for catalog status and tier fields; preserve unknown descriptive text as strings. Parse optional list/map fields to empty collections, but require all identity, status, data-plane, and tier fields. Validate that every legacy name is nonblank and does not collide with another metric's current name.

- [x] **Step 4: Expose the complete catalog API projection**

Extend `MetricCatalogEntry` without renaming existing JSON properties. Add `catalogVersion` and `sourceSha256` to a catalog envelope so the frontend can invalidate caches; retain the legacy list endpoint response through a compatibility query flag if an existing test requires it.

- [x] **Step 5: Run GREEN and catalog wiring tests**

```powershell
mvn "-Dtest=MetricCatalogContractTest,MetricsRegistryCatalogDelegationTest" test
Push-Location observability/backend
mvn "-Dtest=BackendMetricCatalogTest,V10MetricCatalogContractTest,MetricsCatalogContractTest" test
Pop-Location
```

- [x] **Step 6: Commit runtime catalog alignment**

```powershell
git add src/main/java/com/mobileagent/app/observability/metrics/MetricCatalog.java src/main/java/com/mobileagent/app/observability/metrics/MetricCatalogLoader.java observability/backend/src/main/java/com/observability/metrics/BackendMetricCatalog.java observability/backend/src/test/java/com/observability/metrics/BackendMetricCatalogTest.java observability/backend/src/test/java/com/observability/metrics/V10MetricCatalogContractTest.java
git commit -m "feat(metrics): expose V10 catalog governance fields"
```

---

### Task 5: Add honest data states, derived evaluation, and bounded batch query

**Files:**
- Modify: `observability/backend/src/main/java/com/observability/metrics/MetricDataStatus.java`
- Create: `observability/backend/src/main/java/com/observability/metrics/MetricThresholdStatus.java`
- Modify: `observability/backend/src/main/java/com/observability/metrics/MetricQueryResult.java`
- Create: `observability/backend/src/main/java/com/observability/metrics/DerivedMetricEvaluator.java`
- Create: `observability/backend/src/main/java/com/observability/metrics/MetricThresholdEvaluator.java`
- Create: `observability/backend/src/main/java/com/observability/dto/MetricBatchQueryRequest.java`
- Modify: `observability/backend/src/main/java/com/observability/service/MetricsQueryService.java`
- Modify: `observability/backend/src/main/java/com/observability/controller/MetricsQueryController.java`
- Create: `observability/backend/src/test/java/com/observability/metrics/DerivedMetricEvaluatorTest.java`
- Create: `observability/backend/src/test/java/com/observability/metrics/MetricThresholdEvaluatorTest.java`
- Create: `observability/backend/src/test/java/com/observability/controller/MetricsBatchQueryControllerTest.java`

**Interfaces:**
- `MetricDataStatus`: `FRESH`, `NO_DATA`, `STALE`, `WAITING_SOURCE`, `WAITING_EVALUATION`, `WAITING_EXTERNAL`, `NOT_IMPLEMENTED`, `UNAVAILABLE`.
- `MetricThresholdStatus`: `OK`, `WARN`, `RISK`, `UNKNOWN`.
- `MetricQueryResult` includes `MetricThresholdStatus thresholdStatus`; it is `UNKNOWN` unless the catalog target status is active and the current value is valid.
- `POST /api/v1/metrics/query/batch` consumes `MetricBatchQueryRequest(List<String> metricIds, Instant from, Instant to, String step)` and returns a map keyed by metric ID.
- Batch limit: 95 unique IDs, range `<= 24h`, allowed step `5m`; per-item errors do not fail the envelope.

- [x] **Step 1: Add RED state and batch tests**

```java
assertThat(resultForAvailableMetricWithoutPoints.status()).isEqualTo(MetricDataStatus.NO_DATA);
assertThat(resultForWaitingEvaluation.status()).isEqualTo(MetricDataStatus.WAITING_EVALUATION);
assertThat(batch.data()).containsKeys("RUN-002", "GOV-004");
assertThat(batch.data().get("GOV-004").status()).isEqualTo(MetricDataStatus.WAITING_EVALUATION);
```

Test duplicate IDs are deduplicated, 96 IDs are rejected, and one unavailable source does not erase successful siblings.

- [x] **Step 2: Add RED derived formula tests**

```java
assertThat(evaluator.ratio(8, 10, 1)).contains(0.8);
assertThat(evaluator.ratio(0, 0, 1)).isEmpty();
assertThat(evaluator.complement(0.8)).contains(0.2);
```

Verify source-status propagation and minimum-sample enforcement.

Add threshold tests for `HIGH_BAD`, `LOW_BAD`, and inactive/unsupported targets:

```java
assertThat(evaluator.evaluate(activeHighBad, 90)).isEqualTo(MetricThresholdStatus.RISK);
assertThat(evaluator.evaluate(activeLowBad, 0.92)).isEqualTo(MetricThresholdStatus.WARN);
assertThat(evaluator.evaluate(waitingSourceTarget, 123)).isEqualTo(MetricThresholdStatus.UNKNOWN);
```

- [x] **Step 3: Run RED**

```powershell
Push-Location observability/backend
mvn "-Dtest=DerivedMetricEvaluatorTest,MetricThresholdEvaluatorTest,MetricsBatchQueryControllerTest,MetricQueryAdapterContractTest" test
Pop-Location
```

- [x] **Step 4: Implement explicit state factories**

Add `MetricQueryResult.noData`, `waitingEvaluation`, `waitingExternal`, `notImplemented`, and `unavailable`. Preserve `FRESH` for compatibility instead of renaming it to `AVAILABLE`; this is the concrete implementation of the spec's “available data” state.

- [x] **Step 5: Implement catalog-declared derivation**

Support `RATIO` and `ONE_MINUS_RATIO` only. Resolve declared source IDs through governed queries in the same window; require all sources `FRESH`, a nonzero denominator, and `sampleCount >= minimumSampleCount`. Otherwise return the most specific waiting/no-data status.

- [x] **Step 6: Implement threshold evaluation**

Evaluate only structured `ACTIVE` targets. `HIGH_BAD` compares warning/risk upper bounds; `LOW_BAD` compares lower bounds; incomplete, candidate, or waiting-source targets return `UNKNOWN`. Attach the result to each query response after selecting the latest valid point.

- [x] **Step 7: Implement batch governance and per-item isolation**

Validate IDs through `BackendMetricCatalog`, short-circuit directory waiting states without querying Prometheus, and run eligible queries with a fixed maximum concurrency of eight. Return each failure as `UNAVAILABLE` with safe source metadata; never include exception messages.

- [x] **Step 8: Run GREEN and cache/fallback regressions**

```powershell
Push-Location observability/backend
mvn "-Dtest=DerivedMetricEvaluatorTest,MetricThresholdEvaluatorTest,MetricsBatchQueryControllerTest,MetricQueryAdapterContractTest,CachedMetricQueryServiceTest,CachedMetricQueryServiceConditionTest" test
Pop-Location
```

- [x] **Step 9: Commit query contract**

```powershell
git add observability/backend/src/main/java/com/observability/metrics/MetricDataStatus.java observability/backend/src/main/java/com/observability/metrics/MetricThresholdStatus.java observability/backend/src/main/java/com/observability/metrics/MetricQueryResult.java observability/backend/src/main/java/com/observability/metrics/DerivedMetricEvaluator.java observability/backend/src/main/java/com/observability/metrics/MetricThresholdEvaluator.java observability/backend/src/main/java/com/observability/dto/MetricBatchQueryRequest.java observability/backend/src/main/java/com/observability/service/MetricsQueryService.java observability/backend/src/main/java/com/observability/controller/MetricsQueryController.java observability/backend/src/test/java/com/observability/metrics/DerivedMetricEvaluatorTest.java observability/backend/src/test/java/com/observability/metrics/MetricThresholdEvaluatorTest.java observability/backend/src/test/java/com/observability/controller/MetricsBatchQueryControllerTest.java
git commit -m "feat(metrics): add batch queries and explicit data states"
```

---

### Task 6: Correct Prometheus/SQL identity, units, freshness, and evaluation boundaries

**Files:**
- Modify: `observability/backend/src/main/java/com/observability/metrics/SqlMetricQueryAdapter.java`
- Modify: `observability/backend/src/main/java/com/observability/metrics/PrometheusMetricQueryAdapter.java`
- Modify: `observability/prometheus/recording-rules.yml`
- Modify: `observability/prometheus/rule-tests.yml`
- Modify: `observability/backend/src/test/java/com/observability/metrics/MetricQueryAdapterContractTest.java`
- Create: `observability/backend/src/test/java/com/observability/metrics/MetricIdentityMigrationTest.java`

**Interfaces:**
- SQL queries current and governed legacy canonical names for one metric ID, then returns one ordered series without double-counting identical facts.
- Ratio values remain canonical fractions in backend responses; UI conversion to percent is driven by `displayUnit`.
- Online confidence series cannot resolve metrics marked `WAITING_EVALUATION`.

- [x] **Step 1: Add RED identity, unit, and freshness tests**

Create fixtures for a renamed metric with historical canonical name, a fraction `0.013`, a stale point, and a QLT accuracy metric marked waiting evaluation. Assert one historical result, fraction preservation, `STALE`, and no confidence substitution.

- [x] **Step 2: Add RED Prometheus uniqueness tests**

In `rule-tests.yml`, assert one output series per `(metric_id, window, statistic, governed dimensions)` and that transport labels `ai_metric_id`/`ai_metric_kind` are absent from the recorded result.

- [x] **Step 3: Run RED adapter tests and promtool**

```powershell
Push-Location observability/backend
mvn "-Dtest=MetricQueryAdapterContractTest,MetricIdentityMigrationTest" test
Pop-Location
promtool test rules observability/prometheus/rule-tests.yml
```

- [x] **Step 4: Implement governed legacy-name reads and exact status propagation**

Use `BackendMetricCatalog.physicalCanonicalNames(metricId)` in SQL; deduplicate by observed timestamp and source identity. Keep `sourceUpdatedAt` from the selected source and compare it to the catalog freshness SLA.

- [x] **Step 5: Normalize recording-rule labels**

Aggregate away `ai_metric_id`, `ai_metric_kind`, exporter/job/service transport labels before adding canonical `metric_id`; retain only catalog-allowed business dimensions. Remove the QLT-003 online-confidence compatibility rule.

- [x] **Step 6: Run GREEN**

```powershell
Push-Location observability/backend
mvn "-Dtest=MetricQueryAdapterContractTest,MetricIdentityMigrationTest,PrometheusMetricQueryAdapterWiringTest,SqlMetricQueryAdapterWiringTest" test
Pop-Location
promtool check rules observability/prometheus/recording-rules.yml observability/prometheus/alert-rules.yml
promtool test rules observability/prometheus/rule-tests.yml
```

- [x] **Step 7: Commit data-plane corrections**

```powershell
git add observability/backend/src/main/java/com/observability/metrics/SqlMetricQueryAdapter.java observability/backend/src/main/java/com/observability/metrics/PrometheusMetricQueryAdapter.java observability/prometheus/recording-rules.yml observability/prometheus/rule-tests.yml observability/backend/src/test/java/com/observability/metrics/MetricQueryAdapterContractTest.java observability/backend/src/test/java/com/observability/metrics/MetricIdentityMigrationTest.java
git commit -m "fix(metrics): preserve identity and source truth across adapters"
```

---

### Task 7: Make the metrics monitor fully catalog- and state-driven

**Files:**
- Create: `observability/frontend/src/pages/metric-monitor/metricMonitorModel.js`
- Create: `observability/frontend/src/pages/metric-monitor/useMetricMonitorData.js`
- Modify: `observability/frontend/src/pages/MetricsMonitorPage.jsx`
- Modify: `observability/frontend/src/api/client.js`
- Modify: `observability/frontend/src/pages/__tests__/MetricsMonitorPage.test.jsx`
- Create: `observability/frontend/src/pages/metric-monitor/__tests__/metricMonitorModel.test.js`

**Interfaces:**
- `fetchMetricBatch({ metricIds, from, to, step })` posts to `/metrics/query/batch`.
- `rangeToQuery("1h"|"6h"|"24h", now)` returns exact ISO `from/to` and `5m` step.
- `classifyMetric(entry, result)` returns `{ dataState, thresholdState, includeInHealth }`, using the backend `thresholdStatus` rather than reparsing target text.
- `toDisplayValue(value, entry)` converts a canonical fraction to percent only when `displayUnit === "%"`.

- [x] **Step 1: Add RED model tests**

```javascript
expect(rangeToQuery('24h', NOW).from).toBe('2026-08-29T03:00:00.000Z');
expect(classifyMetric(availableEntry, noDataResult).includeInHealth).toBe(false);
expect(classifyMetric(waitingEvaluationEntry, undefined).dataState).toBe('WAITING_EVALUATION');
expect(toDisplayValue(0.013, percentEntry)).toBe(1.3);
```

- [x] **Step 2: Extend page tests for all 95 entries and batch loading**

Assert that the page sends every visible metric ID, range changes issue a new request with a new `from`, no-data tiles are not green/normal, and API failure shows unavailable state instead of seeded numbers.

- [x] **Step 3: Run RED**

```powershell
Push-Location observability/frontend
npm test -- --run MetricsMonitorPage metricMonitorModel
Pop-Location
```

- [x] **Step 4: Extract the model and data hook**

Move range, unit, direction, and state logic out of the page. Load catalog first, select IDs by `displayTier`/user filters, call the batch API, and retain per-item results. Remove `seededValue` and automatic `mockMode`; an explicit development-only demo toggle may use fixtures but must not alter health counts.

- [x] **Step 5: Replace REALTIME_MAP semantics with catalog fields**

Keep `/metrics/realtime` only for legacy dashboard consumers. MetricsMonitor cards use batch results for current value, source, freshness, and points. Remove the duplicate `D6` key and all 84/78/6h hardcoded copy.

- [x] **Step 6: Render independent status summaries and accessible cards**

Show fresh, no-data/stale, unavailable, and waiting buckets separately. Show OK/WARN/RISK only for entries with valid values and active thresholds. Preserve Enter/Space opening and return focus when the detail modal closes.

- [x] **Step 7: Run GREEN and frontend build**

```powershell
Push-Location observability/frontend
npm test
npm run build
Pop-Location
```

Expected: all tests pass, no duplicate-object-key warning, and no automatic simulated values.

- [x] **Step 8: Commit the monitor fix**

```powershell
git add observability/frontend/src/pages/metric-monitor observability/frontend/src/pages/MetricsMonitorPage.jsx observability/frontend/src/api/client.js observability/frontend/src/pages/__tests__/MetricsMonitorPage.test.jsx
git commit -m "fix(frontend): make metric monitor catalog-driven"
```

---

### Task 8: Unify JSON/SSE lifecycle and remove fabricated business facts

**Files:**
- Create: `src/main/java/com/mobileagent/app/observability/TurnLifecycleMetrics.java`
- Modify: `src/main/java/com/mobileagent/app/controller/BankController.java`
- Modify: `src/main/java/com/mobileagent/app/infrastructure/SseOutputAdapter.java`
- Create: `src/test/java/com/mobileagent/app/observability/TurnLifecycleMetricsTest.java`
- Create: `src/test/java/com/mobileagent/app/controller/BankControllerObservabilityTest.java`
- Modify: `observability/backend/src/main/java/com/observability/config/SchemaInitializer.java`
- Modify: `observability/backend/src/main/resources/application.yml`
- Modify: `observability/backend/src/main/resources/schema.sql`
- Modify: `observability/backend/src/main/java/com/observability/model/BusinessEvent.java`
- Modify: `observability/backend/src/main/java/com/observability/dto/BusinessEventIngestRequest.java`
- Modify: `observability/backend/src/main/java/com/observability/service/BusinessEventService.java`
- Modify: `observability/backend/src/main/java/com/observability/repository/BusinessEventRepository.java`
- Modify: `observability/backend/src/test/java/com/observability/service/BusinessEventQueryServiceTest.java`
- Create: `observability/backend/src/test/java/com/observability/config/SchemaInitializerBusinessEventTest.java`
- Create: `observability/backend/src/test/java/com/observability/service/BusinessEventIdempotencyTest.java`
- Modify: `observability/frontend/src/services/businessEvents.js`
- Modify in dirty secondary checkout: `D:\GitHub\mobile-ai-bank-ui\src\lib\track.ts`
- Modify in dirty secondary checkout: `D:\GitHub\mobile-ai-bank-ui\src\hooks\useChat.ts`
- Modify in dirty secondary checkout as needed: `D:\GitHub\mobile-ai-bank-ui\src\App.tsx` and interactive components
- Create in dirty secondary checkout: focused client event/SSE tests if the current test stack is absent, or add the minimal test stack needed for deterministic contracts

**Interfaces:**
- `TurnLifecycleMetrics.instrument(String sessionId, Flux<StreamChunk> source)` returns one instrumented Flux shared by JSON and SSE.
- Active-turn gauge increments on subscription and decrements exactly once on complete, error, or cancel.
- RUN-002/RUN-025 remain server turn durations; RUN-001 is never recorded by the server and is supplied only by the mobile client after a real request reaches a terminal SSE state.
- `observability.demo.seed-business-events` defaults to `false`.
- New clients send `event_id`; duplicate nonblank IDs are accepted idempotently and stored once. Legacy null IDs remain accepted for API compatibility.

- [x] **Step 1: Add RED JSON/SSE lifecycle tests**

Use `StepVerifier` and a fake recorder to assert first chunk once, completion once, error once, cancellation once, and active gauge returns to zero for each terminal signal. Assert `BankController` does not call RUN-001.

- [x] **Step 2: Add RED seed-isolation tests**

```java
initializer.initializeSchema();
verify(businessEventRepository, never()).saveAll(any());
```

With explicit demo property true, seed deterministic fixtures marked `channel=demo`; production/default mode writes none. Existing count tests must create their own fixtures rather than expect 1,284/96. Add an idempotency test that posts the same `event_id` twice and asserts one row.

- [x] **Step 3: Run RED in root and backend**

```powershell
mvn "-Dtest=TurnLifecycleMetricsTest,BankControllerObservabilityTest" test
Push-Location observability/backend
mvn "-Dtest=SchemaInitializerBusinessEventTest,BusinessEventQueryServiceTest,BusinessEventIdempotencyTest" test
Pop-Location
```

- [x] **Step 4: Implement one Reactor lifecycle wrapper**

Use `Flux.defer` for per-subscription start and `doFinally` with an `AtomicBoolean` for exactly-once closure. Do not infer BUS-002 or AGT-016/017 from CHAT/intent names: those metrics require authoritative handoff/fallback and Skill-run events. Remove JSON-only metrics and active-turn code from `BankController`.

- [x] **Step 5: Make SSE disposal symmetric**

Capture the `Disposable` returned by subscription; dispose it from emitter completion, timeout, and error callbacks. Guard `[DONE]` and `completeWithError` so only one terminal path wins. Log safe error type rather than exception message.

- [x] **Step 6: Disable implicit business-event seeding and harden the SDK**

Default the seed flag false. Add nullable unique `event_id` to `business_events`, request DTO, model, repository, and service; return success without a second insert for a duplicate nonblank ID. Generate the ID once in the mobile SDK and reuse it across a bounded retry so duplicate delivery stores one row. Record page/session/card interactions only at actual mobile call sites. Record RUN-001 from `performance.now()` immediately before the fetch through the first terminal SSE state; do not relabel server duration as client E2E. Core-business submission/settlement still stays waiting when no authoritative downstream result exists.

- [x] **Step 7: Verify the dirty mobile client incrementally**

Run its existing `npm run lint` and `npm run build` before and after edits. Add deterministic tests for event ID reuse/idempotent retry, actual click call sites, and RUN-001 terminal timing. Keep observability delivery failures isolated from product actions, but expose a safe diagnostic counter/status so silent loss is visible during acceptance.

- [x] **Step 8: Run GREEN and event/outbox regressions**

```powershell
mvn "-Dtest=TurnLifecycleMetricsTest,BankControllerObservabilityTest,SessionBridgeOutboxTest,TransactionalSessionEventPublisherTest" test
Push-Location observability/backend
mvn "-Dtest=SchemaInitializerBusinessEventTest,BusinessEventQueryServiceTest,BusinessEventIdempotencyTest,SessionEventIngestServiceTest" test
Pop-Location
```

- [x] **Step 9: Commit lifecycle and data-integrity fixes**

```powershell
git add src/main/java/com/mobileagent/app/observability/TurnLifecycleMetrics.java src/main/java/com/mobileagent/app/controller/BankController.java src/main/java/com/mobileagent/app/infrastructure/SseOutputAdapter.java src/test/java/com/mobileagent/app/observability/TurnLifecycleMetricsTest.java src/test/java/com/mobileagent/app/controller/BankControllerObservabilityTest.java observability/backend/src/main/java/com/observability/config/SchemaInitializer.java observability/backend/src/main/resources/application.yml observability/backend/src/main/resources/schema.sql observability/backend/src/main/java/com/observability/model/BusinessEvent.java observability/backend/src/main/java/com/observability/dto/BusinessEventIngestRequest.java observability/backend/src/main/java/com/observability/service/BusinessEventService.java observability/backend/src/main/java/com/observability/repository/BusinessEventRepository.java observability/backend/src/test/java/com/observability/config/SchemaInitializerBusinessEventTest.java observability/backend/src/test/java/com/observability/service/BusinessEventQueryServiceTest.java observability/backend/src/test/java/com/observability/service/BusinessEventIdempotencyTest.java observability/frontend/src/services/businessEvents.js
git commit -m "fix(observability): unify turn lifecycle and isolate demo events"
```

---

### Task 9: Repair routing, H2 schema, and frontend test/build defects

**Files:**
- Modify: `src/main/java/com/mobileagent/app/router/domain/DomainRouter.java`
- Create: `src/test/java/com/mobileagent/app/router/domain/DomainRouterDeterministicTest.java`
- Create: `src/test/java/com/mobileagent/app/controller/BankControllerRerouteContractTest.java`
- Modify: `src/test/java/com/mobileagent/IntegrationFlowTest.java`
- Modify: `pom.xml`
- Modify: `observability/backend/src/main/java/com/observability/model/ToolCall.java`
- Modify: `observability/backend/src/main/resources/schema.sql`
- Modify: `observability/backend/src/test/java/com/observability/session/SessionSchemaContractTest.java`
- Modify: `observability/frontend/src/test/setup.js`
- Modify: `observability/frontend/vitest.config.js`
- Modify: `observability/frontend/vite.config.js`
- Modify: `observability/frontend/package.json`
- Modify: `observability/frontend/package-lock.json`

**Interfaces:**
- A non-excluded single deterministic keyword hit returns that domain immediately and updates last domain.
- Multi-domain input still routes ORCHESTRATION; excluded domains never return from deterministic routing.
- JPA and SQL use the same physical index columns `tool_name, "timestamp"`.

- [x] **Step 1: Add RED deterministic routing tests**

```java
assertThat(router.route("s1", "我要转账", Set.of()).domain()).isEqualTo("TRANSFER");
assertThat(router.route("s1", "查账单", Set.of()).domain()).isEqualTo("BILL");
assertThat(router.route("s1", "转账理财", Set.of()).domain()).isEqualTo("ORCHESTRATION");
assertThat(router.route("s1", "我要转账", Set.of("TRANSFER")).domain()).isNotEqualTo("TRANSFER");
```

Mock `ChatClient` and verify it is not invoked for an unambiguous single-domain hit.

- [x] **Step 2: Run RED**

```powershell
mvn "-Dtest=DomainRouterDeterministicTest" test
```

Expected: current router calculates a single-domain result but falls through to LLM.

- [x] **Step 3: Return single deterministic results correctly**

Inside `if (deterministic != null)`, after excluded-domain validation, apply the same safe span, last-domain, hit, intent, and router-decision recording used by the special cases, then return the result. Keep ORCHESTRATION and UNSUPPORTED behavior unchanged.

- [x] **Step 4: Correct stale integration expectations and isolate external coverage**

Update test03 to accept `WEALTH_RECOMMEND`, which matches current routing rules. Add `BankControllerRerouteContractTest` with mocked handlers that emits REROUTE from WEALTH and then completes in TRANSFER, proving test22 without a provider. Add a deterministic last-domain/short-answer test for test31. Tag `IntegrationFlowTest` `external` and configure Surefire to exclude the group by default; add a Maven `external-tests` profile that clears the exclusion only when the operator supplies credentials.

- [x] **Step 5: Add RED schema contract for the tool-call index**

Assert both `ToolCall` annotation and `schema.sql` name physical columns `tool_name` and quoted `timestamp`; current property-name annotation must fail.

- [x] **Step 6: Fix the index and frontend warnings**

Change JPA index to `columnList = "tool_name, \\"timestamp\\""`. Stub `HTMLCanvasElement.prototype.getContext` in test setup. Align the Vite 5 test stack by pinning Vitest to `2.1.9` and regenerating the lockfile, removing the Vite-8/Oxc mixed-transform warning. Add route-level lazy imports plus deterministic `react`, `antd`, and `charts` manual chunks; keep the default warning threshold so an oversized bundle is fixed rather than hidden.

- [x] **Step 7: Run GREEN regressions**

```powershell
mvn "-Dtest=DomainRouterDeterministicTest,BankControllerRerouteContractTest" test
Push-Location observability/backend
mvn "-Dtest=SessionSchemaContractTest" test
Pop-Location
Push-Location observability/frontend
npm test
npm run build
Pop-Location
```

The provider-backed `IntegrationFlowTest` suite is optional under the `external-tests` profile and must never restore credential fallbacks. Its three historical behaviors are mandatory through deterministic contract tests.

- [x] **Step 8: Commit non-metric defect fixes**

```powershell
git add src/main/java/com/mobileagent/app/router/domain/DomainRouter.java src/test/java/com/mobileagent/app/router/domain/DomainRouterDeterministicTest.java src/test/java/com/mobileagent/app/controller/BankControllerRerouteContractTest.java src/test/java/com/mobileagent/IntegrationFlowTest.java pom.xml observability/backend/src/main/java/com/observability/model/ToolCall.java observability/backend/src/main/resources/schema.sql observability/backend/src/test/java/com/observability/session/SessionSchemaContractTest.java observability/frontend/src/test/setup.js observability/frontend/vitest.config.js observability/frontend/vite.config.js observability/frontend/package.json observability/frontend/package-lock.json
git commit -m "fix: repair routing and build-time correctness defects"
```

---

### Task 9A: Mark RUN-024 and REL-006 as honest waiting-source metrics

**Why this task was added:** Final live verification exposed two catalog entries that cannot be computed from the declared sources. RUN-024 needs task-success-scoped token attribution, not all tokens divided by intent count. REL-006 needs a five-condition availability decision, not the complement of one error metric.

**Files:**
- Modify: `tools/observability/MetricCatalogGenerator.java`
- Modify generated: `src/main/resources/observability/metric-catalog-v1.yaml`
- Modify: `src/main/java/com/mobileagent/app/observability/metrics/MetricCatalog.java`
- Modify: `src/main/java/com/mobileagent/app/observability/metrics/MicrometerMetricRecorder.java`
- Modify: `observability/backend/src/main/java/com/observability/metrics/BackendMetricCatalog.java`
- Modify: `observability/backend/src/main/java/com/observability/service/MetricsQueryService.java`
- Modify: `observability/prometheus/recording-rules.yml`
- Modify: `src/test/java/com/mobileagent/app/observability/metrics/MetricCatalogContractTest.java`
- Modify: `observability/backend/src/test/java/com/observability/service/MetricsQueryServiceGovernedQueryTest.java`

**Interfaces:**
- Adds directory `ImplementationStatus.WAITING_SOURCE` independently from `TargetStatus.WAITING_SOURCE`.
- RUN-024 and REL-006 catalog entries return `WAITING_SOURCE`, empty points, `source=catalog`, and never call Prometheus/SQL/derived ports.
- Realtime Agent/backend ingest rejects these IDs until their dedicated source contracts exist.
- Prometheus contains no RUN-024 or REL-006 approximation.

- [x] **Step 1: Add RED catalog and query short-circuit tests**

Assert both IDs have directory status `WAITING_SOURCE`, neither appears in recording rules, batch/single query returns `MetricDataStatus.WAITING_SOURCE`, and no realtime port is called.

- [x] **Step 2: Run RED and record the exact failures**

```powershell
mvn "-Dtest=MetricCatalogContractTest" test
Push-Location observability/backend
mvn "-Dtest=MetricsQueryServiceGovernedQueryTest" test
Pop-Location
```

Recorded RED on 2026-09-01: root 8 tests/2 failures; backend 8 tests/1 failure.

- [ ] **Step 3: Generate the new catalog status**

Add an explicit generator registry for `RUN-024` and `REL-006`, validate both IDs exist, return `WAITING_SOURCE` before general AVAILABLE mapping, and regenerate YAML from the corrected workbook. Do not alter the workbook target status to fake an implementation source.

- [ ] **Step 4: Thread the enum through Agent and backend**

Add `WAITING_SOURCE` to both directory enums; reject realtime recording/ingest; add it to backend non-realtime statuses; map catalog query state to `MetricQueryResult.waitingSource(query, "catalog")`. Update exhaustive switches rather than adding a default branch that hides future states.

- [ ] **Step 5: Remove the incorrect recording rule**

Delete the dedicated RUN-024 block and update the group comment. Do not add a REL-006 rule. This task alone changes the current count to 33 recording and 3 alert rules; Task 9C must also delete BUS-003, so 33 is not the final V10 count.

- [ ] **Step 6: Run GREEN focused verification**

```powershell
mvn "-Dtest=MetricCatalogContractTest" test
Push-Location observability/backend
mvn "-Dtest=MetricsQueryServiceGovernedQueryTest" test
Pop-Location
observability\prometheus-3.14.0.windows-386\promtool.exe check rules observability\prometheus\recording-rules.yml observability\prometheus\alert-rules.yml
observability\prometheus-3.14.0.windows-386\promtool.exe test rules observability\prometheus\rule-tests.yml
```

- [ ] **Step 7: Restart a clean backend and verify live status**

Run the 95-item 1h/6h/24h verifier. Expected invariant: `WAITING_SOURCE=2`, `NOT_IMPLEMENTED=0`; NO_DATA/FRESH/STALE may change with the current data window.

- [ ] **Step 8: Commit the waiting-source correction**

```powershell
git add tools/observability/MetricCatalogGenerator.java src/main/resources/observability/metric-catalog-v1.yaml src/main/java/com/mobileagent/app/observability/metrics/MetricCatalog.java src/main/java/com/mobileagent/app/observability/metrics/MicrometerMetricRecorder.java observability/backend/src/main/java/com/observability/metrics/BackendMetricCatalog.java observability/backend/src/main/java/com/observability/service/MetricsQueryService.java observability/prometheus/recording-rules.yml src/test/java/com/mobileagent/app/observability/metrics/MetricCatalogContractTest.java observability/backend/src/test/java/com/observability/service/MetricsQueryServiceGovernedQueryTest.java
git commit -m "fix(observability): mark unsupported derived metrics waiting source"
```

---

### Task 9B: Restore the catalog-defined production and D7 hierarchy views

**Why this task was reopened:** The monitor correctly queries 95/95 IDs but renders the whole catalog directly. It does not consume `implementationPriority`, `displayTier`, or `governanceTier`, so the approved reversible simplification is missing.

**Files:**
- Modify: `observability/frontend/src/pages/metric-monitor/metricMonitorModel.js`
- Modify: `observability/frontend/src/pages/metric-monitor/useMetricMonitorData.js` only if query/display separation needs a new return field
- Modify: `observability/frontend/src/pages/MetricsMonitorPage.jsx`
- Modify: `observability/frontend/src/pages/metric-monitor/__tests__/metricMonitorModel.test.js`
- Modify: `observability/frontend/src/pages/__tests__/MetricsMonitorPage.test.jsx`

**Interfaces:**
- Network query remains all 95 IDs for every time window.
- Default production view excludes the six LOW entries.
- D7 default promotes top KPI 8, keeps risk child 3 reachable, places governance drawer 4 in a collapsed governance section, and hides derived hidden 1 until full-catalog mode.
- UI shows both queried count (`95/95`) and displayed count, so simplification cannot look like missing ingestion.

- [ ] **Step 1: Add RED view-model and page tests**

Build a 95-entry fixture with six LOW entries and a complete D7 8/3/4/1 distribution. Assert the batch still contains 95 IDs while default rendering follows the production/D7 rules; full mode exposes every entry.

- [ ] **Step 2: Implement pure display selection**

Add a deterministic model function that selects entries by view mode without mutating the catalog or query ID set. Unknown/blank tiers outside D7 remain governed by implementation priority; unknown D7 tiers fail visibly in tests rather than silently disappear.

- [ ] **Step 3: Add production/full and governance-drawer controls**

Preserve D1-D7, sub-dimension, status, search and sorting filters. Add accessible buttons/switches with clear queried/displayed counts. Keep focus behavior and detail modal semantics.

- [ ] **Step 4: Run frontend GREEN and production build**

```powershell
Push-Location observability/frontend
npm test
npm run build
Pop-Location
```

- [ ] **Step 5: Commit the hierarchy view**

```powershell
git add observability/frontend/src/pages/metric-monitor/metricMonitorModel.js observability/frontend/src/pages/metric-monitor/useMetricMonitorData.js observability/frontend/src/pages/MetricsMonitorPage.jsx observability/frontend/src/pages/metric-monitor/__tests__/metricMonitorModel.test.js observability/frontend/src/pages/__tests__/MetricsMonitorPage.test.jsx
git commit -m "fix(frontend): apply catalog hierarchy to metric monitoring"
```

---

### Task 9C: Audit every implementation status and remove unsupported BUS-002/003 facts

**Why this task was added:** The generator assigns `AVAILABLE` to every metric not listed in a small waiting/proxy registry. A source review proved that BUS-002 and BUS-003 are marked AVAILABLE even though both declare a missing `ExternalBusinessEventAdapter`; BUS-003 also has a recording rule with an unproduced numerator and a denominator that contradicts the workbook. This means catalog count and query-shape tests alone cannot prove implementation coverage.

**Files:**
- Create: `tools/observability/metric-implementation-evidence.tsv`
- Modify: `tools/observability/MetricCatalogGenerator.java`
- Modify generated: `src/main/resources/observability/metric-catalog-v1.yaml`
- Modify: `src/test/java/com/mobileagent/app/observability/metrics/MetricCatalogContractTest.java`
- Create: `src/test/java/com/mobileagent/app/observability/metrics/MetricImplementationEvidenceContractTest.java`
- Modify: `observability/backend/src/test/java/com/observability/service/MetricsQueryServiceGovernedQueryTest.java`
- Modify: `observability/prometheus/recording-rules.yml`
- Modify: `observability/prometheus/rule-tests.yml`
- Update: `docs/specs/AI_Agent可观测指标体系_0830V10-全量整改结果-0830.md`

**Interfaces:**
- The UTF-8 TSV evidence manifest has exactly one row per catalog ID with: `metric_id`, `implementation_status`, `evidence_type`, `producer_ref`, `source_signal`, `query_ref`, `test_ref`, `dependency_owner`, and `missing_contract`. Tabs are structural separators; field values cannot contain tabs or newlines.
- The generator must reject missing/duplicate/unknown evidence rows. It must no longer default an unreviewed ID to AVAILABLE.
- `AVAILABLE`/`PROXY` rows require a concrete producer or standard mapping, a query path, and executable test evidence. A DTO, collection label, frontend card, or test-only injected point is insufficient.
- Waiting rows require an owner, missing evidence contract, and honest short-circuit state. The workbook target status remains a separate threshold-evidence axis.
- BUS-002 and BUS-003 become `WAITING_EXTERNAL`; single/batch query returns empty points with `source=catalog` and does not call Prometheus/SQL/derived ports.
- `mbank_human_click` remains an event-plane click fact and must not be projected to BUS-001/002/003 without external effective-handoff evidence.
- Prometheus has no BUS-003 rule until both qualified numerator and eligible-session denominator have real producers.

- [ ] **Step 1: Add RED status, query, and rule tests for BUS-002/003**

Assert both entries are `WAITING_EXTERNAL`, queries short-circuit, the BUS-003 rule is absent, and `BusinessEventMetricProjector` does not turn `mbank_human_click` into these metrics.

- [ ] **Step 2: Build the 95-row evidence inventory before changing other statuses**

For every ID, classify one of: direct governed recorder, standard OTel mapping, business-event projection, valid Prometheus rule, SQL/external adapter, valid derived evaluator, evaluation dependency, external dependency, or missing internal source. Record exact file/class/method/series/test references. Heuristic searches may identify candidates but cannot be used as final classification.

- [ ] **Step 3: Make the generator evidence-driven and fail closed**

Read the evidence TSV, require exact ID parity with D1-D7/catalog, and derive `implementation_status` from it. Reject AVAILABLE/PROXY rows whose referenced producer/query/test evidence is blank or invalid. Regenerate YAML; report the reviewed distribution rather than asserting the current provisional distribution as final.

- [ ] **Step 4: Correct BUS-002/003 and delete the invalid rule**

Set both to `WAITING_EXTERNAL`, reuse the existing waiting-state short circuit, delete the BUS-003 recording rule and fixture, and update comments. After deleting both RUN-024 and BUS-003 from the current 34-rule baseline, the provisional count is 32 recording and 3 alert rules unless the evidence audit justifies another reviewed rule change.

- [ ] **Step 5: Run focused GREEN and evidence-manifest negative tests**

```powershell
mvn "-Dtest=MetricCatalogContractTest,MetricImplementationEvidenceContractTest" test
Push-Location observability/backend
mvn "-Dtest=MetricsQueryServiceGovernedQueryTest,BusinessEventMetricProjectorTest" test
Pop-Location
observability\prometheus-3.14.0.windows-386\promtool.exe check rules observability\prometheus\recording-rules.yml observability\prometheus\alert-rules.yml
observability\prometheus-3.14.0.windows-386\promtool.exe test rules observability\prometheus\rule-tests.yml
```

Negative fixtures must fail for a missing ID, duplicate ID, AVAILABLE row without a producer, non-existent source path, derived source without evidence, and waiting row without an owner/contract.

- [ ] **Step 6: Re-run all 95 live queries and freeze the evidence matrix**

Verify all reviewed waiting IDs short-circuit; every remaining AVAILABLE/PROXY ID has an evidence row and a valid query path. The current four proven corrections produce a provisional 57/1/2/22/13 split, but the final distribution is whatever the completed evidence audit justifies. Record all changes from the current 61/1/0/22/11 baseline.

- [ ] **Step 7: Commit the evidence-driven status correction**

```powershell
git add tools/observability/metric-implementation-evidence.tsv tools/observability/MetricCatalogGenerator.java src/main/resources/observability/metric-catalog-v1.yaml src/test/java/com/mobileagent/app/observability/metrics/MetricCatalogContractTest.java src/test/java/com/mobileagent/app/observability/metrics/MetricImplementationEvidenceContractTest.java observability/backend/src/test/java/com/observability/service/MetricsQueryServiceGovernedQueryTest.java observability/prometheus/recording-rules.yml observability/prometheus/rule-tests.yml docs/specs/AI_Agent可观测指标体系_0830V10-全量整改结果-0830.md
git commit -m "fix(observability): make metric availability evidence driven"
```

---

### Task 10: Full verification, browser acceptance, and evidence matrix

**Files:**
- Modify: `tools/verify-observability.ps1`
- Modify: `docs/specs/observability/design/2026-08-30-observability-v10-full-remediation-design.md`
- Create: `docs/tests/observability/AI业务可观测0830V10全量整改测试说明书-v1.0-0902.md`
- Create: `docs/tests/observability/AI业务可观测0830V10全量整改测试用例-v1.0-0902.md`
- Create: `docs/tests/observability/AI业务可观测0830V10全量整改阶段测试报告-20260902.md`
- Create: `docs/specs/AI_Agent可观测指标体系_0830V10-全量整改结果-0830.md`
- Create: `outputs/01a04bb0-6c48-7783-9834-782bc4e8ebc0/metrics-monitor-*.png`

**Interfaces:**
- Verification script exits nonzero on catalog count/hash drift, test/build failure, invalid Prometheus rules, or missing required API status fields.
- Evidence matrix columns: metric ID, catalog status, data plane, implementation path, source, current data status, test evidence, external dependency.

- [x] **Step 0: Reconcile the design, test specification, cases, and stage report**

Ensure all four documents use the same 95 count, workbook hashes, state axes, ports, task statuses and evidence dates. Validate headings, links, case IDs and the explicit distinction between historical GREEN, current RED, BLOCKED and WAITING_EXTERNAL. Status counts must be labelled current snapshot, provisional after proven corrections, or final evidence-audited distribution; never mix the three.

Completed 2026-09-02: five documentation assets (including this implementation plan) were reconciled; 116 test case IDs are unique, all Markdown code fences are balanced, the design contains exactly one `整改进度` chapter, and `git diff --check` passes. The stage conclusion remains FAIL because implementation gates are still open.

- [ ] **Step 1: Run clean scoped verification**

```powershell
mvn test
Push-Location observability/backend
mvn test
Pop-Location
Push-Location observability/frontend
npm test
npm run build
Pop-Location
promtool check rules observability/prometheus/recording-rules.yml observability/prometheus/alert-rules.yml
promtool test rules observability/prometheus/rule-tests.yml
```

Record exact totals and any runtime warnings separately from pass/fail.

- [ ] **Step 2: Run catalog and workbook verification**

Regenerate YAML to a temporary path and byte-compare it with the checked-in file. Verify 95 unique IDs, D1-D7 complete coverage, D7 16-item tier distributions, zero formula errors, source SHA-256, and original workbook hash unchanged.

- [ ] **Step 3: Start the real local stack, mobile client, and run API smoke checks**

Use the existing startup/verification scripts and start `D:\GitHub\mobile-ai-bank-ui` against the Agent and observability backend. Verify health, 95-item catalog, batch 1h/6h/24h queries, representative FRESH/NO_DATA/STALE/WAITING/UNAVAILABLE cases, source/freshness fields, and that an empty database has zero business events by default before the mobile client generates real events.

- [ ] **Step 4: Run real-browser acceptance**

Use the browser/Playwright skill first against the mobile client to send representative chat, transfer, wealth, interrupted/resume, and error/cancel scenarios, then against `http://127.0.0.1:8765`. Confirm SSE event order, terminal behavior, RUN-001/client events in storage, and their metric query visibility. Capture all-dimension view, D7 view, 24h selection, a fresh-or-stale detail, and a waiting-evaluation detail. Verify keyboard activation, modal focus return, no horizontal clipping, and console error count zero in both UIs.

- [ ] **Step 5: Produce the evidence matrix and remaining external actions**

Document every V10 ID. Distinguish implemented-with-data, implemented-no-current-data, waiting evaluation, waiting external/client/business source, and not implemented. Include external credential rotation/log cleanup as an unresolved operator action until the user confirms it was completed outside the repo.

- [ ] **Step 6: Run `git diff --check` and inspect only intended changes**

```powershell
git diff --check
git status --short
git log --oneline -12
```

- [ ] **Step 7: Commit verification artifacts and report**

```powershell
git add tools/verify-observability.ps1 docs/specs/AI_Agent可观测指标体系_0830V10-全量整改结果-0830.md
git commit -m "docs: add V10 remediation evidence"
```

- [ ] **Step 8: Perform completion verification before reporting success**

Re-run the commands whose results support the final claims, inspect the corrected workbook and screenshots, and report any external dependency or unresolved defect plainly. Do not call the task complete solely because tests pass.
