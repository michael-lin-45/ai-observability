import React from 'react';
import { render, cleanup, fireEvent, act } from '@testing-library/react';
import { afterEach, test, expect, vi } from 'vitest';
import GraphRunView from '../GraphRunView';
import { buildTvdTrace } from '../tvdModel';
import captured from './fixtures/account-query-l2-core-1126.json';

afterEach(() => { cleanup(); vi.useRealTimers(); });

function mount(mutate = () => {}) {
  const data = structuredClone(captured);
  mutate(data);
  const tvd = buildTvdTrace(data);
  return render(<GraphRunView tvd={tvd} onSelect={() => {}} />);
}

function replay(view) {
  fireEvent.click(view.getByTestId('tvd-replay'));
  const seen = new Set();
  for (let i = 0; i < 20; i++) {
    act(() => { vi.advanceTimersByTime(700); });
    view.container.querySelectorAll('path[data-edge].runedge').forEach(edge => {
      seen.add(edge.getAttribute('data-from') + '->' + edge.getAttribute('data-to'));
    });
  }
  return seen;
}

test('actual L2 definition and recorded executions render the four current nodes and replay proven edges', () => {
  vi.useFakeTimers();
  const view = mount();
  for (const id of ['start', 'query_balance', 'format_balance', 'end'])
    expect(view.container.querySelector(`[data-nodeid="${id}"]`)).not.toBeNull();
  expect(view.container.querySelector('[data-nodeid="validate_account"]')).toBeNull();
  expect(view.container.querySelector('[data-nodeid="choose_account"]')).toBeNull();
  expect(view.container.querySelectorAll('path[data-edge-state="OBSERVED"]')).toHaveLength(3);
  expect(replay(view)).toEqual(new Set(['start->query_balance', 'query_balance->format_balance', 'format_balance->end']));
});

test('real node spans without predecessor evidence do not animate a fabricated business path', () => {
  vi.useFakeTimers();
  const view = mount(data => { data.businessRuns[0].edges = []; });
  expect(view.container.querySelectorAll('path[data-edge-state="OBSERVED"]')).toHaveLength(0);
  expect(replay(view)).toEqual(new Set());
});

test('another run cannot lend its transfer evidence to this account trace', () => {
  vi.useFakeTimers();
  const view = mount(data => { data.businessRuns[0].runId = 'different-account-run'; });
  expect(view.container.querySelectorAll('path[data-edge-state="OBSERVED"]')).toHaveLength(0);
  expect(replay(view)).toEqual(new Set());
});
