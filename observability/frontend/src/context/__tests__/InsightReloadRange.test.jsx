import React from 'react';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { AppProvider, useAppContext } from '../AppContext';
import { InsightSnapshotProvider } from '../InsightSnapshotContext';
import { ALL_AUTHORIZED, SystemScopeProvider, useSystemScope } from '../SystemScopeContext';
import useInsightTabSlice from '../../hooks/useInsightTabSlice';

const fixture = vi.hoisted(() => ({
  user: null,
  fetchAuthorizedSystems: vi.fn(async () => []),
  fetchInsightSnapshot: vi.fn(),
  fetchInsightTab: vi.fn(),
  refreshInsightSnapshot: vi.fn(),
}));

vi.mock('../../security/AuthContext', () => ({ useOptionalAuth: () => ({ user: fixture.user }) }));
vi.mock('../../api/client', () => fixture);

const jiuwen = 'bank-jiuwen';
const spring = 'bank-spring-ai';
const alice = { id: 'alice', readableSystemKeys: [jiuwen, spring], systemScopeRevision: 'r1' };
const entry = { key: 'insight-history-entry', usr: { marker: 'route-state' } };

function ReadSlice() {
  useInsightTabSlice('external');
  return null;
}

function Controls({ query }) {
  const { state, dispatch } = useAppContext();
  const { mode, selectSystem, saveScopeForReload } = useSystemScope();
  return (
    <>
      <output data-testid="range">{state.timeRange}</output>
      <output data-testid="mode">{mode}</output>
      <button onClick={() => selectSystem(jiuwen)}>Jiuwen</button>
      <button onClick={() => selectSystem(spring)}>Spring</button>
      <button onClick={() => selectSystem(ALL_AUTHORIZED)}>All authorized</button>
      <button onClick={() => saveScopeForReload()}>Save without range</button>
      <button onClick={() => dispatch({ type: 'SET_TIME_RANGE', payload: '1h' })}>Last hour</button>
      <button onClick={() => dispatch({ type: 'SET_TIME_RANGE', payload: '7d' })}>Last week</button>
      <button onClick={() => saveScopeForReload(state.timeRange)}>Save reload</button>
      {query && <InsightSnapshotProvider><ReadSlice /></InsightSnapshotProvider>}
    </>
  );
}

function chain(query = true) {
  return (
    <SystemScopeProvider>{fixture.user && <AppProvider><Controls query={query} /></AppProvider>}</SystemScopeProvider>
  );
}

beforeEach(() => {
  fixture.user = alice;
  window.history.replaceState(entry, '', '/insight?tab=external');
  fixture.fetchInsightSnapshot.mockReset().mockImplementation(async ({ systemKey, range }) => ({
    snapshotId: 'snap-1', appliedSystems: systemKey ? [systemKey] : [jiuwen, spring],
    window: { range, from: '2026-12-04T01:00:00Z', to: '2026-12-04T02:00:00Z', step: '5m' },
    coverage: [], dataReadiness: {}, topInsights: [], tabSummaries: {},
  }));
  fixture.fetchInsightTab.mockReset().mockImplementation(async (_tab, { systemKey }) => ({
    snapshotId: 'snap-1', tabKey: 'external', appliedSystems: systemKey ? [systemKey] : [jiuwen, spring],
  }));
});

afterEach(() => window.history.replaceState(null, '', '/'));

async function expectQuery(range, systemKey) {
  await waitFor(() => expect(fixture.fetchInsightTab).toHaveBeenCalledTimes(1));
  expect(fixture.fetchInsightSnapshot).toHaveBeenCalledTimes(1);
  const overview = fixture.fetchInsightSnapshot.mock.calls[0][0];
  const [tab, detail] = fixture.fetchInsightTab.mock.calls[0];
  expect({ range: overview.range, systemKey: overview.systemKey }).toEqual({ range, systemKey });
  expect(tab).toBe('external');
  expect(detail).toMatchObject({ snapshotId: 'snap-1', range });
  expect(detail.systemKey).toBe(systemKey);
}

test.each([
  ['one hour for the selected system', '1h', jiuwen],
  ['one week for the selected system', '7d', jiuwen],
  ['24 hours for the selected system', '24h', jiuwen],
  ['one hour for all currently authorized systems', '1h', undefined],
])('active reload restores %s from the first read only', async (_label, range, systemKey) => {
  const previous = render(chain(false));
  if (systemKey) fireEvent.click(screen.getByRole('button', { name: 'Jiuwen' }));
  if (range === '7d') fireEvent.click(screen.getByRole('button', { name: 'Last week' }));
  if (range === '1h') fireEvent.click(screen.getByRole('button', { name: 'Last hour' }));
  const write = vi.spyOn(window.history, 'replaceState');
  try {
    fireEvent.click(screen.getByRole('button', { name: 'Save reload' }));
    expect(write).toHaveBeenCalledTimes(1);
  } finally {
    write.mockRestore();
  }
  expect(window.history.state.obsScopeForReload.range).toBe(range);
  previous.unmount();

  const reloaded = render(chain());
  await expectQuery(range, systemKey);
  expect(screen.getByTestId('range')).toHaveTextContent(range);
  expect(window.history.state).toEqual(entry);
  reloaded.unmount();

  fixture.fetchInsightSnapshot.mockClear();
  fixture.fetchInsightTab.mockClear();
  render(chain());
  await expectQuery('24h', undefined);
});

test.each([undefined, '365d', ['1h']])('an old or unsupported marker (%j) preserves the authorized scope with the normal range', async range => {
  window.history.replaceState({
    ...entry, obsScopeForReload: { subject: alice.id, systemKey: jiuwen, ...(range === undefined ? {} : { mode: 'single', range }) },
  }, '');
  render(chain());
  await expectQuery('24h', jiuwen);
  expect(window.history.state).toEqual(entry);
});

test.each([
  ['withdrawn system grant', { ...alice, readableSystemKeys: [spring] }],
  ['different account with access to both systems', { ...alice, id: 'bob' }],
])('%s needs an explicit new selection and does not restore the old range', async (_label, currentUser) => {
  window.history.replaceState({
    ...entry, obsScopeForReload: { subject: alice.id, systemKey: jiuwen, mode: 'single', range: '1h' },
  }, '');
  fixture.user = currentUser;
  render(chain());
  expect(screen.getByTestId('mode')).toHaveTextContent('selection-required');
  expect(fixture.fetchInsightSnapshot).not.toHaveBeenCalled();
  expect(fixture.fetchInsightTab).not.toHaveBeenCalled();
  fireEvent.click(screen.getByRole('button', { name: 'Spring' }));
  await expectQuery('24h', spring);
});

test('logging out and in again in the same document uses the ordinary range', async () => {
  window.history.replaceState({
    ...entry, obsScopeForReload: { subject: alice.id, systemKey: jiuwen, mode: 'single', range: '1h' },
  }, '');
  const { rerender } = render(chain());
  await expectQuery('1h', jiuwen);
  fixture.user = null;
  rerender(chain());
  expect(screen.queryByTestId('range')).not.toBeInTheDocument();
  fixture.fetchInsightSnapshot.mockClear();
  fixture.fetchInsightTab.mockClear();
  fixture.user = { ...alice, id: 'bob' };
  rerender(chain());
  await expectQuery('24h', undefined);
});

test('an explicit all selection clears a pending single marker and can save the range in its place', async () => {
  const previous = render(chain(false));
  fireEvent.click(screen.getByRole('button', { name: 'Jiuwen' }));
  fireEvent.click(screen.getByRole('button', { name: 'Last hour' }));
  fireEvent.click(screen.getByRole('button', { name: 'Save reload' }));
  expect(window.history.state.obsScopeForReload).toMatchObject({
    subject: alice.id, mode: 'single', systemKey: jiuwen, range: '1h',
  });

  fireEvent.click(screen.getByRole('button', { name: 'All authorized' }));
  fireEvent.click(screen.getByRole('button', { name: 'Save without range' }));
  expect(window.history.state).toEqual(entry);

  fireEvent.click(screen.getByRole('button', { name: 'Save reload' }));
  expect(window.history.state.obsScopeForReload).toEqual({
    subject: alice.id, mode: 'all', systemKey: null, range: '1h',
  });
  previous.unmount();

  const reloaded = render(chain());
  await expectQuery('1h', undefined);
  expect(window.history.state).toEqual(entry);

  fixture.user = null;
  reloaded.rerender(chain());
  expect(screen.queryByTestId('range')).not.toBeInTheDocument();
  fixture.fetchInsightSnapshot.mockClear();
  fixture.fetchInsightTab.mockClear();
  fixture.user = { ...alice, id: 'bob' };
  reloaded.rerender(chain());
  await expectQuery('24h', undefined);
});
