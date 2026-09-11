# Metric Availability Remediation Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use `superpowers:executing-plans` to implement this plan task-by-task. Every implementation step follows TDD: write a failing test, run it, make the smallest change, then run the focused and regression tests.

**Goal:** Move the Demo from an untruthful metric catalog/query surface to a fail-closed, evidence-backed surface, while implementing the technically solvable metric fixes and producing real browser E2E evidence.

**Architecture:** The TSV evidence manifest remains the single implementation-status input. The generator produces the 95-ID YAML catalog; backend `MetricQueryPort` short-circuits external/waiting metrics; durable BusinessEvent/metric_fact remains truth and Redis remains cache. Frontend reducers use catalog semantics instead of treating the latest 5m bucket as every window's total.

**Tech Stack:** Java 17, Spring Boot 3.5.5, Maven, H2, Prometheus recording rules, React 18/Vite, Vitest, Playwright, Python seed scripts.

**Spec:** `docs/specs/observability/design/15-指标可用性整改设计-0909.md` and `docs/specs/observability/design/16-指标可用性整改开发详细设计-0909.md`

**Test plan:** `docs/tests/observability/指标可用性整改测试方案-20260909.md`, with reusable cases from `docs/tests/observability/AI业务可观测0830V10全量整改测试用例-v1.0-0902.md`.

## Global Constraints

- The 23 former `WAITING_EVALUATION` metrics and `GOV-001/GOV-008` are `WAITING_EXTERNAL` until the external evaluation or security-fence system is connected.
- No online confidence, click text, redaction result, static seed, or internal completion result may stand in for evaluation accuracy, handoff connection, security-fence decisions, or business completion.
- `tools/observability/metric-implementation-evidence.tsv` is the status input; generated YAML must be regenerated, not hand-edited.
- Queries go through `MetricQueryPort`; Redis is cache only; waiting/no-data must not become `0` or `FRESH`.
- Temporary evidence and debug output go only under `tmp/test/` and `tmp/debug/`.
- Preserve unrelated dirty files in the current `dev-obs-v3` checkout and do not edit the dirty sibling mobile checkout until its write permission is available.

---

### Task 1: Freeze external-system status semantics

**Files:**
- Modify: `tools/observability/metric-implementation-evidence.tsv`
- Modify: `tools/observability/MetricCatalogGenerator.java`
- Regenerate: `src/main/resources/observability/metric-catalog-v1.yaml`
- Modify: `src/test/java/com/mobileagent/app/observability/metrics/MetricCatalogContractTest.java`
- Modify: `observability/backend/src/test/java/com/observability/metrics/MetricsCatalogContractTest.java`
- Modify: `observability/backend/src/test/java/com/observability/service/MetricsQueryServiceGovernedQueryTest.java`

**Interfaces:**
- Produces a generated catalog with `AVAILABLE=34`, `WAITING_SOURCE=23`, `WAITING_EVALUATION=0`, `WAITING_EXTERNAL=38`.
- The backend returns `WAITING_EXTERNAL` with empty points and `source=catalog` for all 38 external metrics.

- [x] **Step 1: Write the failing contract assertions.** Assert the 25 migrated IDs (23 evaluation IDs plus `GOV-001/GOV-008`) are `WAITING_EXTERNAL`, assert the four counts, and assert a batch query short-circuits without invoking Prometheus/SQL.
- [x] **Step 2: Run the focused tests and confirm RED.**

```powershell
mvn -q -Dtest=MetricCatalogContractTest test
mvn -q -f observability/backend/pom.xml -Dtest=MetricsCatalogContractTest,MetricsQueryServiceGovernedQueryTest test
```

Expected failure: QLT-003 and the other evaluation IDs remain `WAITING_EVALUATION`; GOV-001/GOV-008 remain `WAITING_SOURCE`; count assertions fail.

- [x] **Step 3: Change only the evidence status rows and generator invariant.** Keep dependency owners explicit (`外部测评系统未接入`, `安全围栏/审计系统未接入`) and allow QLT-003's required labeled evidence to be satisfied by `WAITING_EXTERNAL`.
- [x] **Step 4: Regenerate the YAML from the workbook and TSV.**

```powershell
java -Dfile.encoding=UTF-8 tools/observability/MetricCatalogGenerator.java docs/specs/AI_Agent可观测指标体系_整合_0830V10_整改版.xlsx src/main/resources/observability/metric-catalog-v1.yaml
```

- [x] **Step 5: Run the focused tests and the 95-ID parity check.**
- [x] **Step 6: Update the report/design/test-plan status tables and record the generated catalog hash.**

### Task 2: Remove RUN-014 fake zero and restore governed LLM identity

**Files:**
- Modify: `observability/prometheus/recording-rules.yml`
- Modify: `observability/prometheus/rule-tests.yml`
- Modify: `src/main/java/com/mobileagent/app/observability/ObsChatModel.java`
- Modify: `observability/backend/src/main/java/com/observability/service/OtlpParserService.java`
- Test: existing LLM/Prometheus contract tests under `src/test/java` and `observability/backend/src/test/java`

**Interfaces:**
- `RUN-005/011/012` expose `ai.metric.id`/`ai.metric.kind` in their governed path.
- `RUN-014` emits no sample when either tokens or valid turns have no source fact; the query layer reports `NO_DATA`.

- [x] **Step 1: Add RED rule fixtures.** Add a no-input-series RUN-014 assertion with no expected sample, a one-sided-token fixture, and an old-`llm.*` identity fixture that must resolve to the governed ID or remain unavailable.
- [x] **Step 2: Run the Prometheus/Java contract tests and confirm RED.**
- [x] **Step 3: Remove the `or (... == 0)` branch and add the minimum label-preserving identity mapping.** Do not create a zero fallback or infer a metric ID in each business component.
- [x] **Step 4: Run the focused tests and existing token/LLM tests.**
- [x] **Step 5: If `promtool` is unavailable, save the exact NOT_RUN evidence under `tmp/test/` and keep the Java rule-contract result separate.**

### Task 3: Make range and dashboard reducers semantic

**Files:**
- Modify: `observability/frontend/src/pages/metric-monitor/metricMonitorModel.js`
- Modify: `observability/frontend/src/pages/display-config/evaluateDashboard.js`
- Modify: `observability/frontend/src/pages/DashboardPage.jsx` only if the reducer contract requires it
- Test: `observability/frontend/src/pages/metric-monitor/__tests__/metricMonitorModel.test.js`
- Test: `observability/frontend/src/pages/display-config/__tests__/evaluateDashboard.test.js`

**Interfaces:**
- `toMetricView(entry, result)` and dashboard sample construction use one documented reducer contract.
- Count/counter windows use the complete window value; UV is not bucket-summed; timers/gauges follow catalog aggregation; missing facts remain null.

- [x] **Step 1: Add RED Vitest cases for two counter buckets, two UV buckets, timer weighting, and an empty dashboard result.** Assert that a counter is not equal to the last bucket and UV is not the sum of distinct-user buckets.
- [x] **Step 2: Run the two focused Vitest files and confirm RED.**
- [x] **Step 3: Implement the smallest shared reducer and use it in both monitor and dashboard paths.** Preserve existing multi-dimension selection behavior.
- [x] **Step 4: Run focused Vitest, then the complete frontend test suite.** 17 files / 211 tests passed.
- [x] **Step 5: Add/adjust the Playwright monitor assertion for 1h→6h→24h request and display semantics.** 10/10 monitor E2E passed.

### Task 4: Persist answer-level feedback and keep session satisfaction separate

**Files:**
- Modify: `observability/backend/src/main/java/com/observability/controller/SatisfactionController.java`
- Modify: `observability/backend/src/main/java/com/observability/service/SatisfactionService.java`
- Create: `observability/backend/src/main/java/com/observability/model/AnswerFeedback.java`
- Create: `observability/backend/src/main/java/com/observability/repository/AnswerFeedbackRepository.java`
- Modify: schema/seed files only where the existing H2 initialization pattern requires it
- Test: satisfaction controller/service/query tests under `observability/backend/src/test/java`
- Test/modify only with permission: `D:/GitHub/mobile-ai-bank-ui/src/lib/track.ts`

**Interfaces:**
- POST `/api/v1/ai/satisfaction` accepts `sessionId`, `messageId`, `rating`, `reason`.
- Missing `messageId` is not silently downgraded to answer feedback; session-level satisfaction remains BUS-015 only.
- `answer_id + user_id_hash` is the idempotency key for answer feedback.

- [x] **Step 1: Add RED tests proving messageId is persisted, duplicate answer feedback is idempotent, and QLT-023 denominator is answer-level.**
- [x] **Step 2: Run the focused backend tests and confirm RED.**
- [x] **Step 3: Implement the request mapping, entity/repository, idempotent write, and governed projection using the existing JPA/H2 conventions.**
- [x] **Step 4: Run focused satisfaction/metric tests and the observability backend regression slice.**
- [x] **Step 5: If sibling mobile write access is approved, add the messageId contract to its existing tracker and run its existing tests; otherwise record the cross-repo blocker without modifying that dirty checkout.**

### Task 5: Reuse seeds and add the external-wait / metric E2E matrix

**Files:**
- Modify: `test/observability/e2e-metrics-monitor.spec.mjs`
- Modify: `test/observability/e2e-observability.spec.mjs` only for missing coverage
- Reuse: `scripts/seed/business_seed.py`, `scripts/seed/client_event_seed.py`, `scripts/start-and-verify-e2e.bat`
- Create only under `tmp/test/`: raw API responses, screenshots, console summaries, and DB counts

- [x] **Step 1: Add RED Playwright cases for QLT-003/GOV-001/GOV-008 showing `需外部输入`, empty points, and no normal/zero value.**
- [x] **Step 2: Start the existing stack with the repository script and run the focused E2E file; confirm the new assertion fails before status migration.** The first run hit the stale backend and failed on `WAITING_EVALUATION`.
- [x] **Step 3: Re-run after the implementation; capture catalog API, batch API, page screenshot, console errors, and seed/DB summary under `tmp/test/`.**
- [x] **Step 4: Run existing observability E2E journeys for health, chat, interruption/cancel, and monitor page.** Core smoke 2/2; full Playwright first run 33/34, Trace-080 isolated rerun 1/1.
- [x] **Step 5: Mark external-system cases `WAITING_EXTERNAL` rather than treating them as test failures.**

### Task 6: Final regression and test report

**Files:**
- Create: `docs/tests/observability/指标可用性整改测试报告-20260909.md`
- Modify: `docs/specs/observability/design/16-指标可用性整改开发详细设计-0909.md` issue log
- Modify: `docs/reviews/指标可用性全量排查-20260909.md` implementation status section

- [x] **Step 1: Run 95-ID parity/status checks, root Maven focused tests, observability backend tests, frontend Vitest, and Playwright E2E.**
- [x] **Step 2: Record command, timestamp, branch, result, evidence path, and NOT_RUN/BLOCKED reason for every test group.**
- [x] **Step 3: Re-run the exact failed tests once after each correction; do not convert external waits into PASS.**
- [x] **Step 4: Write the final report with PASS/FAIL/BLOCKED/WAITING_EXTERNAL/NOT_RUN, metric scope, residual defects, and next wave owner.**
- [x] **Step 5: Mark this plan complete only after the report and design issue log are updated.**
