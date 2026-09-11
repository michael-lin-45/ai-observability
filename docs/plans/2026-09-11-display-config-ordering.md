# Display Config Hierarchical Ordering Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add persistent module and in-group metric ordering to both display-configuration tabs and apply it to the dashboard and metric monitor.

**Architecture:** Dashboard ordering continues to use the existing ordered zone/card arrays. Monitor ordering is persisted as dimension-to-module and compound-module-to-metric maps, normalized against the live catalog by pure frontend helpers, and consumed only by the monitor's dimension sort mode.

**Tech Stack:** Java 17 records, Spring Boot/JPA/Jackson, React 18, Ant Design 5, Vitest, Playwright.

**Spec:** `docs/specs/observability/design/20-指标展示配置二级排序-0911.md`

## Global Constraints

- Preserve all existing dirty-worktree changes and edit only feature-related lines.
- Keep D1-D7 order fixed.
- Do not add a drag-and-drop dependency.
- Disable ordering while search or status filtering hides sibling items.
- Missing order fields in historical JSON normalize to empty maps.
- Do not commit or stage unrelated files.

---

### Task 1: Pure monitor-order model

**Files:**
- Create: `observability/frontend/src/pages/display-config/displayOrder.js`
- Create: `observability/frontend/src/pages/display-config/__tests__/displayOrder.test.js`

**Interfaces:**
- Produces: `moveItem(items, index, delta)`, `moduleKey(dimension, subDimension)`, `buildOrderedMonitorTree(catalog, monitor, workingCatalog)`, `moveMonitorModule(monitor, catalog, dimension, subDimension, delta)`, `moveMonitorMetric(monitor, catalog, metricId, delta)`, `applyMonitorOrder(entries, monitor, catalog)`.

- [ ] Write literal-fixture tests for immutable movement, boundaries, module isolation, metric isolation, stale configured values, and appended new catalog entries.
- [ ] Run `npm test -- src/pages/display-config/__tests__/displayOrder.test.js` and confirm failures are caused by the missing module/functions.
- [ ] Implement the minimal pure functions; use `<dimension>::<subDimension>` and normalize empty subdimensions to `未分组`.
- [ ] Re-run the focused test and confirm all cases pass.

### Task 2: Backend persistence and validation

**Files:**
- Modify: `observability/backend/src/main/java/com/observability/display/DisplayConfigDocument.java`
- Modify: `observability/backend/src/main/java/com/observability/display/DisplayConfigService.java`
- Modify: `observability/backend/src/test/java/com/observability/display/DisplayConfigServiceTest.java`

**Interfaces:**
- `MonitorSpec(List<String> hiddenMetricIds, Map<String,List<String>> moduleOrderByDimension, Map<String,List<String>> metricOrderByModule)`.
- Historical one-argument `MonitorSpec(List<String>)` remains available.

- [ ] Add tests that deserialize old JSON, round-trip both order maps, reject unknown/duplicate ordered metric IDs, and preserve order fields during the existing recommendation migration.
- [ ] Run `mvn -Dtest=DisplayConfigServiceTest test` and confirm the new assertions fail against the old record shape/validation.
- [ ] Extend `MonitorSpec` with immutable deep-copied maps; extend validation and migration preservation.
- [ ] Re-run the focused backend test and confirm it passes.

### Task 3: Configuration-page controls

**Files:**
- Modify: `observability/frontend/src/pages/display-config/DisplayConfigPage.jsx`
- Test: `observability/frontend/src/pages/display-config/__tests__/displayOrder.test.js`

**Interfaces:**
- Consumes all Task 1 helpers.
- Draft changes remain local until the existing `onSave()` call.

- [ ] Add component-level assertions for accessible labels, boundary disabled states, and filter-disabled ordering if the pure tests cannot observe these UI contracts.
- [ ] Run the focused frontend tests and confirm the UI-contract assertions fail.
- [ ] Add `UpOutlined`/`DownOutlined` Ant Design text buttons to dashboard zone/card rows and monitor module/metric rows.
- [ ] Keep row-end action groups non-wrapping and update the preview from the same draft arrays.
- [ ] Re-run the focused tests and confirm they pass.

### Task 4: Monitor-page consumption

**Files:**
- Modify: `observability/frontend/src/pages/MetricsMonitorPage.jsx`
- Modify: `observability/frontend/src/pages/metric-monitor/__tests__/metricMonitorModel.test.js` or add focused order-consumption coverage to `displayOrder.test.js`.

**Interfaces:**
- `sortBy === 'dim'` calls `applyMonitorOrder(displayPlan.visible, displayConfig.monitor, catalog)`.
- Other sort modes keep their existing dynamic ranking.

- [ ] Add a failing test with hand-authored D1/D2 modules proving fixed dimension order and custom module/metric order.
- [ ] Run the focused test and confirm the default alphabetical/priority order fails the expected sequence.
- [ ] Integrate `applyMonitorOrder` into dimension sorting and governance-list ordering without changing visibility rules.
- [ ] Re-run focused tests and confirm they pass.

### Task 5: Regression and browser acceptance

**Files:**
- Create: `docs/tests/observability/指标展示配置二级排序测试报告-20260911.md`
- Create selected screenshots under `docs/tests/observability/evidence/`.
- Update: `.planning/display-config-ordering/progress.md`

- [ ] Run frontend focused tests, full Vitest, and `npm run build`; record exact counts.
- [ ] Run backend focused and full Maven tests; record exact counts.
- [ ] Restart/reload the current local stack if necessary and execute ORD-E2E-001 through ORD-E2E-007.
- [ ] Measure desktop and narrow viewport document/table widths; inspect console and failed network requests.
- [ ] Restore any E2E-mutated display configuration to its starting payload after evidence capture.
- [ ] Write the test report with commands, results, screenshots, known warnings, and remaining risks.

