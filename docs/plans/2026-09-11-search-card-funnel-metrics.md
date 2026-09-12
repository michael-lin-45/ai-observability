# Search Card Funnel Metrics Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Implement the correlated card funnel and structured fallback metrics BUS-017, BUS-009, BUS-018, BUS-012, and QLT-027 across the mobile UI, agent, observability backend, catalog, and tests.

**Architecture:** Mobile UI owns viewport impression and click facts. The agent owns terminal outcome reasons and domain success codes. The observability backend persists all correlated events and evaluates governed windowed metrics through `BusinessEventFunnelQuery`.

**Tech Stack:** React 18, TypeScript, Vitest, Java 21, Spring Boot, JPA/H2, Maven, Playwright, XLSX artifact tooling.

**Spec:** `docs/specs/observability/design/25-搜索卡片漏斗与兜底拒答指标开发详细设计-0911.md`

## Global Constraints

- BUS-018 canonical name is `业务引导办理次数`.
- `SUCCESS` and `ACCEPTED` are BUS-012 success results; `ACCEPTED` means Demo application/order accepted, not external settlement.
- Card impressions require actual viewport visibility and deduplicate by exposure.
- QLT-027 uses structured terminal reasons; no response-text matching in metric queries.
- WAITING metrics become AVAILABLE only after producer, source, query, and test evidence all exist.
- Preserve unrelated dirty changes in both repositories. Put transient outputs under `tmp/test` or `tmp/debug`.

---

### Task 1: Freeze design and test contracts

**Files:**
- Create: `docs/specs/observability/design/24-搜索卡片漏斗与兜底拒答指标总体方案-0911.md`
- Create: `docs/specs/observability/design/25-搜索卡片漏斗与兜底拒答指标开发详细设计-0911.md`
- Create: `docs/tests/observability/搜索卡片漏斗与兜底拒答指标测试用例-20260911.md`

- [x] Record the approved names, formulas, event fields, success codes, reason codes, and E2E exit criteria.
- [x] Record conflicts with the 0910 definitions in the issue-tracking section.

### Task 2: Add backend contract and metric RED tests

**Files:**
- Modify: `observability/backend/src/test/java/com/observability/controller/BusinessEventContractTest.java`
- Modify: `observability/backend/src/test/java/com/observability/metrics/BusinessEventFunnelQueryTest.java`

**Produces:** validation for six correlation fields and literal 500/75/70/21 expectations.

- [x] Add controller contract tests for required identifiers and controlled enums (RED first, then GREEN).
- [x] Run the focused tests and confirm the new event/field contract.
- [x] Add query tests for BUS-017/009/018/012/QLT-027, dedupe, NO_DATA, and 24-hour attribution.
- [x] Run the focused tests to GREEN.

### Task 3: Implement backend event persistence and queries

**Files:**
- Modify: `observability/backend/src/main/java/com/observability/dto/BusinessEventIngestRequest.java`
- Modify: `observability/backend/src/main/java/com/observability/model/BusinessEvent.java`
- Modify: `observability/backend/src/main/java/com/observability/controller/BusinessEventController.java`
- Modify: `observability/backend/src/main/java/com/observability/service/BusinessEventService.java`
- Modify: `observability/backend/src/main/java/com/observability/metrics/BusinessEventFunnelQuery.java`

- [x] Add the six fields and controlled validation.
- [x] Persist the fields without changing legacy event behavior.
- [x] Implement correlated dedupe, cohort, attribution, and latest-turn algorithms.
- [x] Run focused tests to GREEN, then the backend metric regression suite.

### Task 4: Add agent terminal-contract RED tests and implementation

**Files:**
- Modify: `src/test/java/com/mobileagent/app/controller/BankControllerObservabilityTest.java`
- Modify or create focused domain/workflow tests for transfer and wealth purchase.
- Modify: `src/main/java/com/mobileagent/app/data/StreamChunk.java`
- Modify: `src/main/java/com/mobileagent/app/data/WorkflowOutput.java`
- Modify: `src/main/java/com/mobileagent/app/execution/GraphExecutionEngine.java`
- Modify: `src/main/java/com/mobileagent/app/controller/BankController.java`
- Modify: `src/main/java/com/mobileagent/app/domain/ChatService.java`
- Modify: `src/main/java/com/mobileagent/app/domain/MultiSubAgentDomainService.java`
- Modify: `src/main/java/com/mobileagent/app/workflow/TransferGraphConfig.java`
- Modify: `src/main/java/com/mobileagent/app/workflow/WealthPurchaseGraphConfig.java`

- [x] Add tests proving explicit fallback is preserved and ERROR wins over domain defaults.
- [x] Add tests for DEPENDENCY_UNAVAILABLE, OUT_OF_SCOPE, REROUTE_EXHAUSTED, SUCCESS, and ACCEPTED.
- [x] Implement the minimal structured fields and propagation, including the orchestration result bridge.
- [x] Run the tests to GREEN and verify existing BUS-002/003 behavior remains unchanged.

### Task 5: Add mobile SDK and rich-card RED tests and implementation

**Files:**
- Modify: `D:/GitHub/mobile-ai-bank-ui/src/lib/track.test.ts`
- Modify: `D:/GitHub/mobile-ai-bank-ui/src/lib/track.ts`
- Create: `D:/GitHub/mobile-ai-bank-ui/src/hooks/useVisibleCardImpression.test.ts`
- Create: `D:/GitHub/mobile-ai-bank-ui/src/hooks/useVisibleCardImpression.ts`
- Modify: `D:/GitHub/mobile-ai-bank-ui/src/components/cards/RichCardRenderer.tsx`
- Modify: `D:/GitHub/mobile-ai-bank-ui/src/components/cards/ProductCardList.tsx`
- Modify: `D:/GitHub/mobile-ai-bank-ui/src/components/MessageBubble.tsx`
- Modify: `D:/GitHub/mobile-ai-bank-ui/src/hooks/useChat.ts`
- Modify: `D:/GitHub/mobile-ai-bank-ui/src/types/chat.ts`

- [x] Add SDK payload, visibility-dedupe, click/start separation, and SUCCESS/ACCEPTED lifecycle tests.
- [x] Implement the event wrappers, tracking context, viewport visibility threshold, and flow lifecycle.
- [x] Run Vitest and production build to GREEN.

### Task 6: Synchronize the authoritative catalog

**Files:**
- Modify: `docs/specs/AI_Agent可观测指标体系_整合_0830V10_整改版_0910全链路口径同步_公式修复.xlsx`
- Modify: `tools/observability/metric-implementation-evidence.tsv`
- Generate: `src/main/resources/observability/metric-catalog-v1.yaml`
- Modify: catalog contract tests as required.

- [x] Render/inspect the workbook before editing (artifact renderer's XLOOKUP `#NAME` limitation recorded).
- [x] Update the five metric rows and directly dependent text/formulas.
- [x] Recalculate/inspect/export the approved authoritative file and verify its SHA-256.
- [x] Update TSV evidence and regenerate YAML from Excel plus TSV.
- [x] Run catalog parity/evidence/contract tests to GREEN.

### Task 7: Update diagnostic presentation and deterministic seed

**Files:**
- Modify the existing funnel/diagnostic configuration and its tests only where catalog names or the new funnel card are consumed.
- Modify: `scripts/seed/business_seed.py` or the current business-event seed owner.

- [x] Add presentation tests for BUS-017/BUS-018/BUS-012 and missing-data semantics.
- [x] Implement catalog-driven labels and the governed business-event query fixture.
- [x] Verify the 500/75/70/21 contract in backend tests; browser E2E verifies a live 1/1/1/1 sample.

### Task 8: E2E and final report

**Files:**
- Modify/create reusable Playwright coverage under `test/`.
- Create: `docs/tests/observability/搜索卡片漏斗与兜底拒答指标测试报告-20260912.md`
- Store transient output: `tmp/test/search-card-funnel-20260912/`

- [x] Run focused and regression suites from both repositories.
- [x] Run browser E2E for card impression, click, start, ACCEPTED completion, and structured fallback.
- [x] Verify governed metric values/status and missing-data semantics in automated tests.
- [x] Save selected evidence and write the final report, including environment/LLM boundaries.
