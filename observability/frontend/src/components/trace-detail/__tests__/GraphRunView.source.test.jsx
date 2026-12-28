import React from 'react';
import { cleanup, render, screen, within } from '@testing-library/react';
import { afterEach, expect, test } from 'vitest';
import { setActiveLocale } from '../../../i18n/locale';
import GraphRunView from '../GraphRunView';
import InspectorPanel from '../InspectorPanel';
import { buildTvdTrace } from '../tvdModel';

afterEach(() => { cleanup(); setActiveLocale('zh-CN'); });

const run = {
  systemKey: 'mall', runId: 'r', sourceStatus: 'partial-succeeded', totalSteps: 3,
  executions: Array.from({ length: 6 }, (_, i) => ({
    nodeId: i % 2 ? 'b' : 'a', executionId: String(i), predecessorNodeId: null,
  })),
  nodes: ['a', 'b'].map(nodeId => ({ nodeId, state: 'OBSERVED' })), edges: [],
};
function model(businessRuns, visits = []) {
  const children = visits.map(nodeId => ({ spanId: nodeId, parentSpanId: 'g', spanKind: 'GRAPH_NODE',
    nodeId, operationName: nodeId, durationMs: 10, children: [] }));
  return buildTvdTrace({
    traceId: 't', systemKey: 'mall', durationMs: 100, businessRuns,
    graphDefinition: JSON.stringify({ graphId: 'g', nodes: [{ id: 'a' }, { id: 'b' }, { id: 'c' }],
      edges: [{ from: 'a', cond: { yes: 'b' } }, { from: 'b', to: 'a' }] }),
    spanTree: [{ spanId: 'g', spanKind: 'GRAPH_RUN', graphId: 'g', graphRunId: 'r',
      operationName: 'graph', durationMs: 100, children }],
    waterfallSpans: [{ spanId: 'g', startOffsetMs: 0 },
      ...visits.map((spanId, i) => ({ spanId, startOffsetMs: 10 + 20 * i }))],
  });
}
function view(businessRuns, visits) {
  return <GraphRunView tvd={model(businessRuns, visits)} onSelect={() => {}} executedOnly />;
}

test('the inspector labels the graph Span result separately from native partial success', () => {
  const panel = businessRuns => {
    const tvd = model(businessRuns);
    const span = { ...tvd.byId.get('g'), statusCode: 'OK', outcome: 'OK' };
    return <InspectorPanel tvd={tvd} span={span} activeTab="at" />;
  };
  const { rerender } = render(panel([run]));
  const chip = () => screen.getByTestId('tvd-dmeta').querySelector('.tvd-chip');
  expect(chip()).toHaveTextContent('Span 状态 · 成功');
  rerender(panel([{ ...run, systemKey: 'other' }]));
  expect(chip()).toHaveTextContent(/^成功$/);
  rerender(panel([{ ...run, sourceStatus: null }]));
  expect(chip()).toHaveTextContent(/^成功$/);
  setActiveLocale('en-US');
  rerender(panel([run]));
  expect(chip()).toHaveTextContent('Span status · Success');
});

test('source steps and received rows stay independent of business success and visit order', () => {
  const { container } = render(view([run]));
  const summary = within(screen.getByLabelText('工作流运行概况'));
  expect(summary.getByText('原生运行状态').nextElementSibling).toHaveTextContent('部分成功');
  expect(summary.getByText('原生步骤数').nextElementSibling).toHaveTextContent(/^3$/);
  expect(summary.getByText('已收到执行条数').nextElementSibling).toHaveTextContent(/^6$/);
  expect(container.querySelector('[data-nodeid="b"]')).not.toBeNull();
  expect(container.querySelector('[data-nodeid="c"]')).toBeNull();
  const edges = container.querySelectorAll('path[data-edge-state]');
  expect(edges.length).toBeGreaterThan(0);
  for (const edge of edges) {
    expect(edge).toHaveAttribute('data-edge-state', 'UNKNOWN');
    expect(edge).toHaveClass('unused');
  }
});

test('adjacent visits do not prove a transition but a received predecessor does', () => {
  const { container, rerender } = render(view([run], ['a', 'b']));
  const edge = () => container.querySelector('path[data-from="a"][data-to="b"]');
  expect(edge()).toHaveAttribute('data-edge-state', 'UNKNOWN');
  expect(edge()).toHaveClass('unused');
  expect(edge()).not.toHaveAttribute('data-evidence-count');
  rerender(view([{ ...run, edges: [{ from: 'a', to: 'b', state: 'OBSERVED', evidenceIds: ['1'] }],
    executions: run.executions.map(row => row.executionId === '1' ? { ...row, predecessorNodeId: 'a' } : row),
  }], ['a', 'b']));
  expect(edge()).toHaveClass('observed');
  expect(edge()).not.toHaveClass('unused');
});

test('only the current authorized run supplies the summary and legacy payloads stay unchanged', () => {
  const { rerender } = render(view([run, { ...run, systemKey: 'other', totalSteps: 99 }]));
  expect(screen.getByLabelText('工作流运行概况')).not.toHaveTextContent('99');
  for (const runs of [[], [run, run], [{ ...run, systemKey: 'other' }], [{ ...run, runId: 'other' }],
    [{ ...run, sourceStatus: null, totalSteps: null }], [{ ...run, sourceStatus: undefined, totalSteps: undefined }]]) {
    rerender(view(runs));
    expect(screen.queryByLabelText('工作流运行概况')).toBeNull();
  }
});

test('English labels distinguish missing values, zero and unrecognized input without echoing raw data', () => {
  setActiveLocale('en-US');
  const { rerender } = render(view([run]));
  expect(screen.getByLabelText('Workflow run summary')).toHaveTextContent('Partial success');
  rerender(view([{ ...run, sourceStatus: 'private-value', totalSteps: 0, executions: [] }]));
  expect(screen.getByText('Source run status').nextElementSibling).toHaveTextContent('Unknown');
  expect(screen.getByText('Source steps').nextElementSibling).toHaveTextContent(/^0$/);
  expect(screen.getByText('Execution records received').nextElementSibling).toHaveTextContent(/^0$/);
  expect(document.body).not.toHaveTextContent('private-value');
  rerender(view([{ ...run, sourceStatus: 'succeeded', totalSteps: null, executions: null }]));
  expect(screen.getByText('Source run status').nextElementSibling).toHaveTextContent('Success');
  expect(screen.getAllByText('Unknown')).toHaveLength(2);
});
