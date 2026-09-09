# Metric Availability Remediation Implementation Plan

> **Status:** Proposed; do not execute until approved  
> **Goal:** Move all 41 technically solvable metrics through fail-closed evidence gates without fabricating external or evaluation facts.  
> **Design:** `docs/specs/observability/design/15-指标可用性整改设计-0909.md`  
> **Test plan:** `docs/tests/observability/指标可用性整改测试方案-20260909.md`

## Phase 0: Governance stop-loss

- [ ] Add release-readiness fields and expanded evidence columns to the catalog generator and TSV contract.
- [ ] Downgrade the 24 technically false AVAILABLE metrics to WAITING_SOURCE until their gates pass.
- [ ] Reclassify BUS-001 as WAITING_EXTERNAL; reserve a new ID if “handoff intent” is still needed.
- [ ] Remove hard-coded AVAILABLE assertions such as RUN-001 and replace them with evidence validation.
- [ ] Add negative tests for missing real call sites, missing semantic tests, and missing runtime evidence.

## Phase 1: Correct formulas and existing server instrumentation

- [ ] REL-018: introduce model-call started/terminal counters and rewrite the recording rule with explicit label alignment.
- [ ] AGT-001/002: introduce run_id and idempotent started/terminal facts.
- [ ] REL-001/005/016: introduce request_id/retry_of and a mutually exclusive reliability outcome taxonomy.
- [ ] RUN-011/012: preserve measurement quality and estimate both input and output when provider usage is absent.
- [ ] RUN-014: derive turn-level Avg/P50/P90 while preserving model/modality.
- [ ] QLT-021/022: split answer feedback from session satisfaction.
- [ ] Fix source timestamp/freshness in business and satisfaction projections.

## Phase 2: Real client producer closure

- [ ] Locate and update the actual mobile banking frontend repository; do not implement only in the observability UI.
- [ ] Add page view, question, session start/terminal, client timing, card exposure/click, process start and jump events.
- [ ] Add event_id, turn_id, session_id, exposure_id and attribution_id propagation.
- [ ] Correct USG cohort filters, first-seen history, channel attribution and session state-machine calculations.
- [ ] Capture browser network, persisted event, metric query and rendered-page evidence for each journey.

## Phase 3: Internal event families

- [ ] Add SkillRunEvent at registry/load/execute boundaries for AGT-016/017/018/019.
- [ ] Materialize QLT-023/024/027 from answer feedback, confidence and controlled-refusal events.
- [ ] Materialize BUS-015 from the existing session satisfaction source after choosing one score contract.
- [ ] Add RedactionEvent and GOV-006 projection without sensitive content.

## Phase 4: Long-window and cross-domain facts

- [ ] Build D7/D30 cohort materialization for USG-009/010 with late-event correction.
- [ ] Complete BUS-008/009/012/017 attribution and exposure cohorts.
- [ ] Add business_scope/source_type for BUS-019, isolated from QLT-011.
- [ ] Extend REL-015 across supported dependencies with common tags and fixtures.

## Phase 5: Verification and release

- [ ] Run static 95-ID parity and fail-closed evidence validation.
- [ ] Run semantic boundary tests, backend integration tests, frontend tests and official promtool fixtures.
- [ ] Run real-client browser E2E and verify console, payload, persistence, query, status and layout.
- [ ] Observe a production-like window for freshness, label coverage, sample count and retry/late-event drift.
- [ ] Promote only metrics with complete producer/source/query/test/runtime evidence to AVAILABLE.
- [ ] Publish the final test report and update the design issue-tracking table.

## Deferred until capability or contract exists

Do not schedule implementation-only closure for: RUN-015/016/021/024/026, REL-003/006, GOV-001/008. Keep explicit owners and missing contracts.

## Excluded external/evaluation scope

Do not fabricate or seed production facts for the 37 excluded metrics listed in the audit report, including BUS-001.

