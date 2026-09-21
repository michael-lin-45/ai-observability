import React from 'react';
import { render, screen, waitFor } from '@testing-library/react';

/**
 * insightSliceHarness — P2 四个 Tab（漏斗 / 外部调用 / 满意度 / 准确率）共用的测试夹具。
 *
 * ★ 为什么抽：这四份 spec 都要「同一份 v2 快照 + 同窗单 Tab 切片」的脚手架，
 *   而脚手架里每一条都不是随手写的 ——
 *   - `overviewPayload` 必须同时给 `catalogVersion`/`sourceSha256`/`ruleVersion`，
 *     否则 `normalizeInsightSnapshot` 会进 notices，页面会显示「契约不完整」横幅，
 *     用例就会在无关的地方变红；
 *   - `metricRow` 的单位/显示单位/阈值状态三件套决定了 KPI 卡的文案形状，
 *     各 spec 自己写会漂移；
 *   - `renderTab` 必须包 `InsightSnapshotProvider`（`useInsightSnapshot` 无 Provider 直接抛错）。
 *
 * ★ 注意：`vi.mock('../../api/client')` **不能**放进本文件 —— `vi.mock` 是按测试文件
 *   提升的，写在被 import 的模块里不会作用于调用方。各 spec 仍需自行声明 mock。
 */

export const SNAP_ID = 'snap-2026-09-14.8-aiins-rules-2026-09-17.2-24h-1789666200';

/**
 * 「等异步落定」的等待预算（★ I-51）。
 *
 * ★ 为什么必须显式给：testing-library 的 `waitFor` 默认上限是 **1000ms**。
 *   实测在 `src/pages/__tests__` 整个目录并行跑时（collect 309s / environment 328s），
 *   `InsightSnapshotProvider` 的首次 fetch 落定会超过 1s ⇒ **单跑绿、全量红**。
 *   注意放宽的是**门禁的等待上限**，不是断言里的期望值 —— 后者才是「用放宽 timeout 消红」，
 *   会一起掩盖真实的竞态与空数据误报。
 */
export const WAIT = { timeout: 5000 };

export const WINDOW = {
  range: '24h',
  from: '2026-09-16T16:00:00Z',
  to: '2026-09-17T16:00:00Z',
};

/** `GET /ai/insights/v2/overview` 的 `data`（字段齐备，避免 notices 干扰） */
export function overviewPayload(snapshotId = SNAP_ID) {
  return {
    snapshotId,
    window: WINDOW,
    catalogVersion: '2026-09-14.8',
    sourceSha256: 'sha-2026-09-14.8',
    ruleVersion: 'aiins-rules-2026-09-17.2',
    generatedAt: '2026-09-17T16:00:00Z',
    coverage: [],
    dataReadiness: { withValue: 44, ruleDefined: 14, waiting: 52 },
    topInsights: [],
    historicalReferences: [],
    dataBacklog: { total: 96, bucketed: 96, autoJudged: 0, unclassified: 0, buckets: [] },
    tabSummaries: {},
  };
}

/** 一行受治理切片（默认形状取自现场：STALE + 观察项 + 有值） */
export function metricRow(overrides = {}) {
  return {
    metricId: 'BUS-007',
    displayName: '提示问触发次数',
    statistic: 'SUM',
    statisticWindow: '5m',
    unit: '{count}',
    displayUnit: '次',
    value: 12,
    sampleSize: 3,
    sliceCount: 1,
    scope: {},
    ageSeconds: 70697,
    pointAgeSeconds: 66900,
    latestPointAt: '2026-09-16T10:50:00Z',
    sourceUpdatedAt: '2026-09-16T18:43:00Z',
    catalogStatus: 'AVAILABLE',
    queryStatus: 'STALE',
    thresholdStatus: 'UNKNOWN',
    thresholdPhrase: null,
    ruleStatus: 'STALE_REFERENCE_ONLY',
    ruleId: 'RULE-X-OBS',
    responsibilityDomain: '业务研发',
    ...overrides,
  };
}

/**
 * `GET /ai/insights/v2/tabs/{key}` 的 `data`。
 *
 * `dataReadiness.ruleDefined` 默认 0：现场多数 Tab 的切片里，带 ruleId 的行几乎全是
 * `STALE_REFERENCE_ONLY`（越阈但过期）⇒ **可产出当前结论的规则数为 0**。
 * 需要「可判定」档的用例显式传值。
 */
export function slicePayload(tabKey, metrics, snapshotId = SNAP_ID, ruleDefined = 0) {
  return {
    snapshotId,
    tabKey,
    window: WINDOW,
    catalogVersion: '2026-09-14.8',
    ruleVersion: 'aiins-rules-2026-09-17.2',
    generatedAt: '2026-09-17T16:00:00Z',
    dataReadiness: { withValue: metrics.filter((row) => row.value != null).length, ruleDefined, waiting: 0 },
    metrics,
    topInsights: [],
    historicalReferences: [],
    dataBacklog: { total: 96, bucketed: 96, autoJudged: 0, unclassified: 0, buckets: [] },
  };
}

/**
 * 等 Tab 的 `data-loading` 归 0（调用方已自行 render 过时用这个）。
 *
 * ★ 必须等 `data-loading` 而不是等标题：标题随卡片外壳立即渲染，数据仍在路上；
 *   全量回归（并发 50+ spec）下裸断言会先于 mock promise 落定执行 —— 漏斗用例已实际翻车。
 *
 * ★ 门禁自身的等待上限必须够宽（默认 5s），不能用 `waitFor` 的默认 1000ms：
 *   实测在 `src/pages/__tests__` 整个目录并行跑时（collect 309s / environment 328s），
 *   provider 的首次 fetch 落定会超过 1s —— 单跑绿、全量红。放宽的是**门禁的等待上限**，
 *   不是断言里的期望值，故不违反「禁止用放宽 timeout 消红」（后者指调大 testTimeout
 *   掩盖真实竞态）。
 */
export async function waitSettled(testId, { timeout = 5000 } = {}) {
  await waitFor(
    () => {
      expect(screen.getByTestId(testId).getAttribute('data-loading')).toBe('0');
    },
    { timeout }
  );
}

/** 渲染 + 等落定（一步到位版）。 */
export async function renderTab(testId, ui, options) {
  const utils = render(ui);
  await waitSettled(testId, options);
  return utils;
}
