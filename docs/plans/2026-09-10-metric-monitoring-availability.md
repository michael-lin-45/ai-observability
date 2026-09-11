# 指标实时监控可用性 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use `superpowers:executing-plans` to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.
> **Execution status (2026-09-10):** 本轮冻结范围已执行完成；下方复选框保留最初施工基线，不作为最终状态。实际结果、设计偏差和证据以 [测试报告](../tests/observability/指标实时监控可用性测试报告-20260910.md) 为准。

**Goal:** Implement truthful answer-feedback, turn-outcome, suggestion, Token and reliability metrics for QLT-021/022/023、BUS-002/003/007/008、RUN-014/024、REL-005/018; synchronize Excel/TSV/YAML/Prometheus/display contracts and verify them through the real mobile UI and observability dashboard.

**Architecture:** The mobile client supplies a stable `turnId`; the agent persists the same ID as `SessionTurn.turnId` and `answer_id`. Durable H2 facts are authoritative: `answer_presented` plus final `answer_feedback` state for QLT, `SessionTurn.outcome_kind` for BUS-002/003, and idempotent `BusinessEvent` suggestion impressions/clicks for BUS-007/008. `MetricQueryPort` adapters expose these facts to the batch API and both dashboard implementations.

**Tech Stack:** Java 17, Spring Boot 3.5.5, Spring Data JPA, H2, Reactor SSE, React 18/Vite, TypeScript, Vitest, Playwright, Python seed scripts.

**Spec:** `docs/specs/observability/design/17-指标实时监控可用性总体方案-0910.md` and `docs/specs/observability/design/18-指标实时监控可用性开发详细设计-0910.md`

## Global Constraints

- QLT-021/022/023 use the latest feedback state per `user_id_hash + answer_id`; repeated same-state submissions are idempotent.
- QLT-021/022 are COUNT metrics; QLT-023 is the evaluated-answer coverage ratio.
- BUS-002/003 use one final outcome per `turn_id`; `fallback`, `chitchat`, and `normal` are mutually exclusive.
- BUS-007/008 use only `mbank_suggestion_impression` and `mbank_suggestion_click`; legacy `mbank_card_click` does not feed the new metric semantics.
- H2 durable facts and `MetricQueryPort` are authoritative; Redis is cache only.
- WAITING/NO_DATA/STALE states must remain explicit and must not become zero or FRESH.
- Do not use online confidence, response-text matching, `mbank_human_click`, static data, or seed data as a production substitute.
- Preserve all unrelated dirty files and the dirty sibling checkout `D:/GitHub/mobile-ai-bank-ui`; do not overwrite it before recording its baseline.
- Temporary logs, raw responses, screenshots, and one-off scripts go under `tmp/test/` or `tmp/debug/`.

---

### Task 1: Freeze the metric catalog semantics

**Files:**
- Modify: `tools/observability/metric-implementation-evidence.tsv`
- Modify: `tools/observability/MetricCatalogGenerator.java`
- Regenerate: `src/main/resources/observability/metric-catalog-v1.yaml`
- Test: `src/test/java/com/mobileagent/app/observability/metrics/MetricCatalogContractTest.java`
- Test: `observability/backend/src/test/java/com/observability/metrics/MetricsCatalogContractTest.java`

**Interfaces:**
- Produces catalog definitions for QLT-021/022 as COUNT, QLT-023/BUS-003/BUS-008 as RATIO, and BUS-002/BUS-007 as COUNT.
- Produces `WAITING_SOURCE` for the seven metrics until runtime evidence is recorded.

- [ ] **Step 1: Add RED catalog assertions.** Assert exact display names, semantic types, units, formulas, data sources, and `WAITING_SOURCE` state for the seven IDs. Assert legacy QLT rate names are compatibility aliases only.
- [ ] **Step 2: Run the focused tests.**

```powershell
mvn -q -Dtest=MetricCatalogContractTest test
mvn -q -f observability/backend/pom.xml -Dtest=MetricsCatalogContractTest test
```

Expected: FAIL because the generated catalog still describes QLT-021/022 as rates and BUS-002/003 as external metrics.

- [ ] **Step 3: Update TSV rows and generator validation.** Keep generated YAML as a generated artifact; do not hand-edit it without changing the TSV input.
- [ ] **Step 4: Regenerate and rerun parity tests.**
- [ ] **Step 5: Record the generated catalog hash and status counts in `tmp/test/metric-catalog-20260910.json`.**

### Task 2: Establish stable turn and answer identity

**Files:**
- Modify: `src/main/java/com/mobileagent/app/controller/BankController.java`
- Modify: `src/main/java/com/mobileagent/app/observability/SessionBridge.java`
- Modify: `src/main/java/com/mobileagent/app/data/StreamChunk.java`
- Modify: `D:/GitHub/mobile-ai-bank-ui/src/lib/api.ts`
- Modify: `D:/GitHub/mobile-ai-bank-ui/src/hooks/useChat.ts`
- Modify: `D:/GitHub/mobile-ai-bank-ui/src/types/chat.ts`
- Test: `src/test/java/com/mobileagent/app/observability/SessionBridgeOutboxTest.java`
- Test: `D:/GitHub/mobile-ai-bank-ui/src/lib/api.test.ts`
- Test: `D:/GitHub/mobile-ai-bank-ui/src/hooks/useChat.test.ts`

**Interfaces:**
- Request body includes `turnId`; server validates and persists it.
- `SessionBridge.reportSession(..., turnId, outcomeKind, fallbackLayer, fallbackReason)` publishes the same ID.
- Terminal SSE event includes `turnId` and `answerId`; for the current one-answer-per-turn contract, `answerId == turnId`.

- [ ] **Step 1: Add failing request/response contract tests.** Verify a supplied turn ID is echoed and stored, missing/invalid IDs are rejected, and a retry with the same turn ID does not create a second terminal turn.
- [ ] **Step 2: Run the focused root and mobile tests.**

```powershell
mvn -q -Dtest=SessionBridgeOutboxTest test
Set-Location D:/GitHub/mobile-ai-bank-ui
npm test -- --run src/lib/api.test.ts src/hooks/useChat.test.ts
```

- [ ] **Step 3: Implement request propagation and terminal-event correlation.** Preserve the existing SSE parser and client timing behavior.
- [ ] **Step 4: Run the focused tests again, then the existing chat/observability regression tests.**

### Task 3: Add answer presentation and latest feedback projection

**Files:**
- Create: `observability/backend/src/main/java/com/observability/model/AnswerPresented.java`
- Create: `observability/backend/src/main/java/com/observability/repository/AnswerPresentedRepository.java`
- Modify: `observability/backend/src/main/java/com/observability/model/AnswerFeedback.java`
- Modify: `observability/backend/src/main/java/com/observability/controller/SatisfactionController.java`
- Modify: `observability/backend/src/main/java/com/observability/service/SatisfactionService.java`
- Modify: `observability/backend/src/main/java/com/observability/metrics/AnswerFeedbackFunnelQuery.java`
- Modify: `observability/backend/src/main/resources/schema.sql`
- Modify: `D:/GitHub/mobile-ai-bank-ui/src/lib/track.ts`
- Modify: `D:/GitHub/mobile-ai-bank-ui/src/components/MessageBubble.tsx`
- Modify: `D:/GitHub/mobile-ai-bank-ui/src/hooks/useChat.ts`
- Test: existing `AnswerFeedbackFunnelQueryTest`, `SatisfactionServiceAnswerFeedbackTest`, `SatisfactionControllerAnswerFeedbackTest`
- Test: add `AnswerPresentedRepositoryTest` and mobile feedback tests beside existing suites

**Interfaces:**
- `POST /api/v1/business-events` accepts `mbank_answer_presented` with `sessionId`, `turnId`, `answerId`, `eventId`, and `presentedAt`.
- `POST /api/v1/ai/satisfaction` accepts `messageId=answerId`; answer feedback is rejected if the answer was not presented for that session.
- Projection returns COUNT values for QLT-021/022 and a RATIO for QLT-023.

- [ ] **Step 1: Add RED tests for answer presentation, answer/session mismatch, latest-state replacement, same-state idempotency, and the `up → down → down` sequence.** Expected result: QLT-021=0, QLT-022=1, QLT-023 numerator=1 for that answer.
- [ ] **Step 2: Run the three existing focused backend test classes and confirm RED.**
- [ ] **Step 3: Add the table/entity/repository and ingest projection.** Enforce `answer_id + user_id_hash` uniqueness and stable event dedupe.
- [ ] **Step 4: Update the mobile completed-answer path.** Send `mbank_answer_presented` once when the completed bubble and feedback controls are mounted; keep the same `answerId` for later feedback.
- [ ] **Step 5: Implement the latest-state query.** Use `answer_presented` as the denominator cohort; exclude empty, failed, cancelled, pending, and THINK-only answers.
- [ ] **Step 6: Run focused backend tests, mobile unit tests, and the existing satisfaction regression suite.**

### Task 4: Instrument and query BUS-002/003 final turn outcomes

**Files:**
- Modify: `observability/backend/src/main/java/com/observability/model/SessionTurn.java`
- Modify: `observability/backend/src/main/java/com/observability/repository/SessionTurnRepository.java`
- Modify: `observability/backend/src/main/java/com/observability/session/SessionMaterializer.java`
- Modify: `src/main/java/com/mobileagent/app/observability/SessionBridge.java`
- Modify: `src/main/java/com/mobileagent/app/observability/session/SessionEvent.java`
- Modify: `src/main/java/com/mobileagent/app/controller/BankController.java`
- Modify: `src/main/java/com/mobileagent/app/router/domain/DomainRouter.java`
- Modify: L1/L2 domain service final fallback boundaries
- Create: `observability/backend/src/main/java/com/observability/metrics/TurnOutcomeFunnelQuery.java`
- Create: `observability/backend/src/main/java/com/observability/metrics/TurnOutcomeFunnelQueryAdapter.java`
- Test: `src/test/java/com/mobileagent/app/router/domain/DomainRouterDeterministicTest.java`
- Test: add `TurnOutcomeContractTest`, `TurnOutcomeFunnelQueryTest`, and materializer assertions

**Interfaces:**
- Controlled fields: `outcomeKind`, `fallbackLayer`, `fallbackReason`, `outcomeVersion`.
- Query uses `distinct turn_id`; it never counts internal reroute attempts separately.

- [ ] **Step 1: Add RED cases for normal, natural chitchat, L0 fallback, L1 fallback, L2/tool/model fallback, cascaded fallback, cancellation, and no-answer error.**
- [ ] **Step 2: Run focused root/backend tests and confirm RED.**
- [ ] **Step 3: Add outcome fields to the safe session projection and persist them on `SessionTurn`.** Do not include raw prompt/answer text in metric labels.
- [ ] **Step 4: Mark final outcome at BankController/domain boundaries.** Give fallback precedence over chitchat when a route failed and then defaulted to CHAT.
- [ ] **Step 5: Implement BUS-002 count and BUS-003 ratio adapter with the same terminal-turn cohort.**
- [ ] **Step 6: Run focused tests and existing router/session regression suites.**

### Task 5: Implement suggestion impression/click events for BUS-007/008

**Files:**
- Modify: `observability/backend/src/main/java/com/observability/dto/BusinessEventIngestRequest.java`
- Modify: `observability/backend/src/main/java/com/observability/model/BusinessEvent.java`
- Modify: `observability/backend/src/main/java/com/observability/service/BusinessEventService.java`
- Modify: `observability/backend/src/main/java/com/observability/service/BusinessEventMetricProjector.java`
- Modify: `observability/backend/src/main/java/com/observability/repository/BusinessEventRepository.java`
- Create: `observability/backend/src/main/java/com/observability/metrics/SuggestionFunnelQuery.java`
- Create: `observability/backend/src/main/java/com/observability/metrics/SuggestionFunnelQueryAdapter.java`
- Modify: `D:/GitHub/mobile-ai-bank-ui/src/lib/track.ts`
- Modify: `D:/GitHub/mobile-ai-bank-ui/src/components/ChatView.tsx`
- Modify: `D:/GitHub/mobile-ai-bank-ui/src/App.tsx`
- Test: `BusinessEventContractTest`, `BusinessEventIdempotencyTest`, `BusinessEventMetricProjectorTest`, `BusinessEventMetricQueryIntegrationTest`
- Test: add mobile `ChatView`/tracking tests for exposure and click

**Interfaces:**
- Events: `mbank_suggestion_impression` and `mbank_suggestion_click`.
- Required click fields: `eventId`, `sessionId`, `suggestionId`, `exposureId`, `surface`, `position`; post-answer clicks also require `answerId`.
- `dedupeKey=impression:<exposureId>:<suggestionId>` or `click:<exposureId>:<suggestionId>`.

- [ ] **Step 1: Add RED backend contract and idempotency tests.** Unknown event fields, missing exposure, and duplicate dedupe keys must be rejected or idempotently ignored according to the contract.
- [ ] **Step 2: Add RED mobile tests.** Verify home and follow-up surfaces emit one impression per visible item, rerender does not duplicate it, and a click links to the current exposure.
- [ ] **Step 3: Extend the event DTO/entity/schema and implement dedupe-key persistence.** Do not map legacy `mbank_card_click` into the new BUS-007 projection.
- [ ] **Step 4: Add `IntersectionObserver`-based visibility tracking and same-exposure click locking in `ChatView`.** Use stable prompt IDs, not prompt text.
- [ ] **Step 5: Implement BUS-007/BUS-008 query adapter with zero-denominator and orphan-click handling.**
- [ ] **Step 6: Run backend/frontend focused tests and the existing event SDK regression suite.**

### Task 6: Update dashboard, metric monitor, and satisfaction display

**Files:**
- Modify: `observability/backend/src/main/java/com/observability/display/DefaultDisplayConfigFactory.java`
- Modify: `observability/frontend/src/components/dashboard/DiagnosisSummary4Cards.jsx`
- Modify: `observability/frontend/src/pages/SatisfactionTab.jsx`
- Modify: `observability/frontend/src/pages/metric-monitor/metricMonitorModel.js`
- Modify: `observability/frontend/src/pages/display-config/evaluateDashboard.js`
- Test: `observability/frontend/src/pages/metric-monitor/__tests__/metricMonitorModel.test.js`
- Test: `observability/frontend/src/pages/display-config/__tests__/evaluateDashboard.test.js`
- Test: add diagnosis/satisfaction card contract tests

**Interfaces:**
- Diagnosis cards use `USG-003` with secondaries `USG-017` and `BUS-001`, and `RUN-024` with secondary `RUN-014`.
- Feedback card uses `QLT-023` primary and COUNT values `QLT-021/022` secondary.
- COUNT cards render numeric counts; RATIO cards render percentages; waiting/no-data values remain null with reason.

- [x] **Step 1: Add RED tests for card IDs, labels, units, and waiting behavior.** Assert no accuracy/conversion titles, two secondaries on the depth card, RUN-024 single-turn average and RUN-014 period total.
- [ ] **Step 2: Update the backend display config, diagnosis-zone migration, and frontend fallback config together.**
- [ ] **Step 3: Update metric monitor reducers and labels for COUNT QLT-021/022.**
- [ ] **Step 4: Run focused Vitest tests and the complete observability frontend suite.**
- [ ] **Step 5: Build the frontend and record the output under `tmp/test/`.**

### Task 7: Extend reusable seeds and automated E2E

**Files:**
- Modify: `scripts/seed/business_seed.py`
- Modify: `scripts/seed/client_event_seed.py`
- Modify: `test/observability/e2e-metrics-monitor.spec.mjs`
- Modify only if needed: `test/observability/e2e-observability.spec.mjs`
- Create only under `tmp/test/`: API snapshots, DB summaries, screenshots, console/network logs

**Interfaces:**
- Seeds create deterministic IDs and can emit the same event sequence repeatedly without duplicate facts.
- E2E uses the real `mobile-ai-bank-ui` browser flow; seed-only results are not production evidence.

- [ ] **Step 1: Add RED E2E assertions for the new catalog formulas and waiting states.**
- [ ] **Step 2: Add seed journeys for one answer state switch, one chitchat, one fallback, home/follow-up impressions, and one click.**
- [ ] **Step 3: Run the focused E2E before implementation and record the expected failure in `tmp/test/`.**
- [ ] **Step 4: After implementation, run the real browser journey: open home → click prompt → receive answer → present follow-up prompts → click prompt → like → switch to dislike.**
- [ ] **Step 5: Query batch API and compare exact expected values to H2 facts and UI cards.**
- [ ] **Step 6: Verify console errors, network payload IDs, no horizontal overflow, and persistence after backend restart.**

### Task 8: Regression, report, and release-state update

**Files:**
- Create: `docs/tests/observability/指标实时监控可用性测试报告-20260910.md`
- Modify after evidence: `tools/observability/metric-implementation-evidence.tsv`
- Regenerate: `src/main/resources/observability/metric-catalog-v1.yaml`
- Append issues to: `docs/specs/observability/design/18-指标实时监控可用性开发详细设计-0910.md`

- [ ] **Step 1: Run catalog parity, root focused Maven, backend focused/full Maven, mobile tests, observability frontend Vitest/build, and Playwright E2E.**
- [ ] **Step 2: Run `promtool test rules` for the unchanged technical rules and record NOT_RUN only if the tool is unavailable.**
- [ ] **Step 3: Record every command, result, timestamp, evidence path, and residual blocker.**
- [ ] **Step 4: Update evidence TSV to AVAILABLE only for metrics with producer, storage, projection, query, semantic tests, and real runtime E2E evidence.**
- [ ] **Step 5: Publish the test report with PASS/FAIL/WAITING_SOURCE/WAITING_EXTERNAL/NOT_RUN separated.**

## Verification command set

```powershell
# Root focused tests
mvn -q -Dtest=MetricCatalogContractTest,SessionBridgeOutboxTest,DomainRouterDeterministicTest test

# Observability backend
mvn -q -f observability/backend/pom.xml test

# Observability frontend
Set-Location observability/frontend
npm test
npm run build

# Real mobile checkout (run only after confirming its dirty baseline)
Set-Location D:/GitHub/mobile-ai-bank-ui
npm test
npm run lint

# E2E from repository root
Set-Location D:/GitHub/mobile-ai-bank-demo
npx playwright test test/observability/e2e-metrics-monitor.spec.mjs
```
