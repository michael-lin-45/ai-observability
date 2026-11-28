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

test('actual L2 definition and recorded executions collapse boundary start/end and replay proven business edges', () => {
  vi.useFakeTimers();
  const view = mount();
  for (const id of ['query_balance', 'format_balance'])
    expect(view.container.querySelector(`[data-nodeid="${id}"]`)).not.toBeNull();
  for (const id of ['start', 'end', 'validate_account', 'choose_account'])
    expect(view.container.querySelector(`[data-nodeid="${id}"]`)).toBeNull();
  expect(view.container.querySelectorAll('path[data-edge-state="OBSERVED"]')).toHaveLength(1);
  expect(replay(view)).toEqual(new Set(['query_balance->format_balance']));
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
