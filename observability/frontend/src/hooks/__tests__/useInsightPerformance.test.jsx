import React from 'react';
import { act, fireEvent, render, renderHook, screen, waitFor, within } from '@testing-library/react';
import { beforeEach, expect, test, vi } from 'vitest';

const { fetchAgentPerformance } = vi.hoisted(() => ({ fetchAgentPerformance: vi.fn() }));
vi.mock('../../api/client', async importOriginal => ({ ...await importOriginal(), fetchAgentPerformance }));

import { SystemScopeContext } from '../../context/SystemScopeContext';
import InsightLatencyPanels from '../../components/InsightLatencyPanels';
import useInsightPerformance from '../useInsightPerformance';

const FIRST_WINDOW = { from: '2026-12-01T08:00:00Z', to: '2026-12-01T09:00:00Z' };
const NEXT_WINDOW = { from: '2026-12-01T08:05:00Z', to: '2026-12-01T09:05:00Z' };
const AFTER_WINDOW = { from: '2026-12-01T08:10:00Z', to: '2026-12-01T09:10:00Z' };
const SPRING = 'mbank-demo';
const JIUWEN = 'mobile-bank-jiuwen-java';

function scopedSystem(system, generation, overrides = {}) {
  return {
    mode: 'single', selectedSystemKey: system, readableSystemKeys: [system], generation,
    isLegacy: false, refreshScope: vi.fn(), ...overrides,
  };
}

function responseFor(system, fields) {
  return { meta: { applied_systems: [system] }, data: fields };
}

function timingRow(system, name, value) {
  return { model: `${system}/${name}`, pairedSamples: 1, pairedTtftP50: value, tpotP50: 4.5 };
}

function TimingPane({ window }) {
  const performance = useInsightPerformance(window, 'llm', 0);
  return <InsightLatencyPanels observations={{ latency: [] }} dimension="llm" performance={performance} />;
}

function pane(scope, window) {
  return <SystemScopeContext.Provider value={scope}><TimingPane window={window} /></SystemScopeContext.Provider>;
}

beforeEach(() => {
  fetchAgentPerformance.mockReset();
});

test('scoped performance retains dedicated timing separately from general data', async () => {
  const row = timingRow(SPRING, 'only-in-timing', 250);
  const kpis = { totalCalls: 2 };
  const usageByIntent = [{ intent: 'TRANSFER', inputTokens: 40 }];
  fetchAgentPerformance.mockResolvedValue(responseFor(SPRING, {
    tables: { llm: [] }, pairedTimingRows: [row], kpis, usageByIntent,
  }));
  const value = scopedSystem(SPRING, 1);
  const wrapper = ({ children }) => <SystemScopeContext.Provider value={value}>{children}</SystemScopeContext.Provider>;
  const { result } = renderHook(() => useInsightPerformance(FIRST_WINDOW, 'llm', 0), { wrapper });
  await waitFor(() => expect(result.current).toMatchObject({
    rows: [], pairedTimingRows: [row], kpis, usageByIntent,
  }));
  expect(fetchAgentPerformance).toHaveBeenCalledWith(expect.objectContaining({
    ...FIRST_WINDOW, dimension: 'llm', includeMeta: true, systemKey: SPRING,
  }));
});

test.each([
  ['legacy response without a timing key', {}],
  ['explicit empty timing array', { pairedTimingRows: [] }],
  ['present but invalid timing payload', { pairedTimingRows: null }],
])('%s keeps its fallback meaning', async (_, fields) => {
  fetchAgentPerformance.mockResolvedValue(responseFor(SPRING, {
    tables: { llm: [timingRow(SPRING, 'legacy-span-model', 111)] }, ...fields,
  }));
  render(pane(scopedSystem(SPRING, 1), FIRST_WINDOW));
  const panel = within(screen.getByTestId('perf-latency-panels'));
  if (Object.hasOwn(fields, 'pairedTimingRows')) {
    expect(await panel.findByText('所选时段暂无可配对的流式样本')).toBeInTheDocument();
    expect(panel.queryByText(SPRING+'/legacy-span-model')).not.toBeInTheDocument();
  } else {
    expect((await panel.findAllByText('111 ms')).length).toBeGreaterThan(0);
    expect(panel.getByText('4.5 ms/token')).toBeInTheDocument();
  }
});

test('clears old timing on a system change and resize, and rejects an aborted response that arrives late', async () => {
  const pending = [];
  fetchAgentPerformance.mockImplementation(args => new Promise(resolve => pending.push({ args, resolve })));
  const oldScope = scopedSystem(SPRING, 1);
  const newScope = scopedSystem(JIUWEN, 2);
  const { rerender } = render(pane(oldScope, FIRST_WINDOW));
  await waitFor(() => expect(pending).toHaveLength(1));
  await act(async () => pending[0].resolve(responseFor(SPRING, {
    pairedTimingRows: [timingRow(SPRING, 'old-window-model', 600)],
  })));
  expect((await screen.findAllByText('600 ms')).length).toBeGreaterThan(0);

  rerender(pane(oldScope, NEXT_WINDOW));
  await waitFor(() => expect(pending).toHaveLength(2));
  expect(screen.queryAllByText('600 ms')).toHaveLength(0);
  rerender(pane(newScope, NEXT_WINDOW));
  await waitFor(() => expect(pending).toHaveLength(3));
  expect(pending[1].args.signal.aborted).toBe(true);
  expect(pending[2].args.systemKey).toBe(JIUWEN);
  expect(pending[2].args.to).toBe(NEXT_WINDOW.to);
  fireEvent(window, new Event('resize'));
  expect(screen.queryAllByText('600 ms')).toHaveLength(0);

  await act(async () => pending[2].resolve(responseFor(JIUWEN, {
    pairedTimingRows: [timingRow(JIUWEN, 'current-model', 90)],
  })));
  expect((await screen.findAllByText(JIUWEN+'/current-model')).length).toBeGreaterThan(0);
  await act(async () => pending[1].resolve(responseFor(SPRING, {
    pairedTimingRows: [timingRow(SPRING, 'late-window-model', 900)],
  })));
  expect(screen.queryByText(SPRING+'/late-window-model')).not.toBeInTheDocument();
  expect(screen.getAllByText('90 ms').length).toBeGreaterThan(0);
});

test('window changes invalidate prior timing and keep the newest response when an older request finishes last', async () => {
  const pending = [];
  fetchAgentPerformance.mockImplementation(args => new Promise(resolve => pending.push({ args, resolve })));
  const value = scopedSystem(SPRING, 1);
  const wrapper = ({ children }) => <SystemScopeContext.Provider value={value}>{children}</SystemScopeContext.Provider>;
  const { result, rerender } = renderHook(({ window }) => useInsightPerformance(window, 'llm', 0), {
    initialProps: { window: FIRST_WINDOW }, wrapper,
  });

  const first = timingRow(SPRING, 'first-window', 600);
  const late = timingRow(SPRING, 'late-window', 900);
  const current = timingRow(SPRING, 'current-window', 90);
  await act(async () => pending[0].resolve(responseFor(SPRING, { pairedTimingRows: [first] })));
  expect(result.current.pairedTimingRows).toEqual([first]);
  rerender({ window: NEXT_WINDOW });
  expect(result.current).toEqual({ rows: [], loading: true });
  rerender({ window: AFTER_WINDOW });
  expect(result.current.pairedTimingRows).toBeUndefined();
  expect(pending[1].args.signal.aborted).toBe(true);
  expect(pending.map(({ args }) => args.to)).toEqual([FIRST_WINDOW.to, NEXT_WINDOW.to, AFTER_WINDOW.to]);

  await act(async () => pending[2].resolve(responseFor(SPRING, { pairedTimingRows: [current] })));
  await act(async () => pending[1].resolve(responseFor(SPRING, { pairedTimingRows: [late] })));
  expect(result.current.pairedTimingRows).toEqual([current]);
});

test('scope validation refuses a dedicated timing response from another system', async () => {
  const scope = scopedSystem(SPRING, 1);
  fetchAgentPerformance.mockResolvedValue(responseFor(JIUWEN, {
    pairedTimingRows: [timingRow(JIUWEN, 'foreign-model', 750)],
  }));
  render(pane(scope, FIRST_WINDOW));
  expect(await screen.findByText('维度数据加载失败')).toBeInTheDocument();
  expect(scope.refreshScope).toHaveBeenCalledTimes(1);
  expect(fetchAgentPerformance).toHaveBeenCalledTimes(2);
  expect(screen.queryByText(JIUWEN+'/foreign-model')).not.toBeInTheDocument();
});
