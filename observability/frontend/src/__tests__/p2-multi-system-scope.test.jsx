import React, { useEffect } from 'react';
import { act, fireEvent, render, renderHook, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, test, vi } from 'vitest';

const authState = vi.hoisted(() => ({ value: null }));
const displayConfigState = vi.hoisted(() => ({ config: null }));
const appState = vi.hoisted(() => ({ timeRange: '24h', demoMetricTimeRange: '7d' }));

vi.mock('../security/AuthContext', () => ({
  useOptionalAuth: () => authState.value,
  useAuth: () => authState.value,
}));
vi.mock('../pages/display-config/DisplayConfigContext', () => ({
  useDisplayConfig: () => displayConfigState,
}));
vi.mock('../context/AppContext', () => ({
  useAppContext: () => ({ state: appState, dispatch: () => {} }),
}));

import client, {
  appendScopeParams,
  exportMetrics,
  fetchInsightSnapshot,
  fetchInsightTab,
  fetchLogs,
  fetchMetricBatch,
  fetchMetricHistory,
  fetchMetricQuery,
  fetchMetricTrend,
  fetchSessions,
  fetchTraces,
  refreshInsightSnapshot,
  serializeParams,
} from '../api/client';
import { SystemScopeProvider, useSystemScope } from '../context/SystemScopeContext';
import SystemScopeSelector from '../components/SystemScopeSelector';
import { fetchWithScopeValidation, useScopedQuery } from '../hooks/useScopedQuery';
import DashboardPage from '../pages/DashboardPage';
import LogViewerPage from '../pages/LogViewerPage';

const DASHBOARD_CATALOG = [{
  metricId: 'USG-002',
  displayName: '接口总请求量',
  instrument: 'COUNTER',
  semanticType: 'COUNT',
  unit: '1',
  displayUnit: '次',
}];

const DASHBOARD_CONFIG = {
  dashboard: {
    zones: [{
      id: 'Z1',
      kind: 'kpi',
      name: '核心指标',
      color: '#1677ff',
      cards: [{ id: 'c1', title: '接口总请求量', primary: { expr: 'USG-002' }, secondary: [] }],
    }],
  },
};

function makeUser(over = {}) {
  return {
    id: 'u-abc',
    username: 'abc',
    permissions: [
      'OBS_DASHBOARD_READ',
      'OBS_METRICS_READ',
      'OBS_SESSION_READ',
      'OBS_TRACE_READ',
      'OBS_LOG_READ',
      'OBS_INSIGHT_READ',
    ],
    readableSystemKeys: ['sys-a', 'sys-b'],
    rollupSystemKeys: ['sys-a', 'sys-b'],
    systemDisplays: {
      'sys-a': '手机银行',
      'sys-b': '信用卡',
      'sys-c': '哨兵系统',
    },
    systemScopeRevision: 'rev-1',
    accessRevision: 10,
    rollupRevision: 2,
    effectiveSystemsByPermission: {
      OBS_DASHBOARD_READ: ['sys-a', 'sys-b'],
      OBS_METRICS_READ: ['sys-a', 'sys-b'],
      OBS_SESSION_READ: ['sys-a', 'sys-b'],
      OBS_TRACE_READ: ['sys-a', 'sys-b'],
      OBS_LOG_READ: ['sys-a', 'sys-b'],
      OBS_INSIGHT_READ: ['sys-a', 'sys-b'],
    },
    rollupSystemsByPermission: {
      OBS_DASHBOARD_READ: ['sys-a', 'sys-b'],
      OBS_METRICS_READ: ['sys-a', 'sys-b'],
      OBS_SESSION_READ: ['sys-a', 'sys-b'],
      OBS_TRACE_READ: ['sys-a', 'sys-b'],
      OBS_LOG_READ: ['sys-a', 'sys-b'],
      OBS_INSIGHT_READ: ['sys-a', 'sys-b'],
    },
    ...over,
  };
}

function SelectSubsetDriver({ keys }) {
  const scope = useSystemScope();
  const appliedRef = React.useRef(false);
  useEffect(() => {
    if (!appliedRef.current && scope.mode !== 'loading') {
      appliedRef.current = true;
      scope.selectSubset(keys);
    }
  }, [scope, keys]);
  return null;
}

describe('P2 Multi-System Scope Frontend Contract (B01–B06, B11, B12, B13, B16)', () => {
  let adapter;
  let originalAdapter;

  beforeEach(() => {
    originalAdapter = client.defaults.adapter;
    adapter = vi.fn(async (config) => ({
      config,
      status: 200,
      statusText: 'OK',
      headers: {},
      data: { code: 0, message: 'OK', data: { content: [], totalElements: 0 } },
    }));
    client.defaults.adapter = adapter;
    document.cookie = 'XSRF-TOKEN=csrf-p2-test';
    displayConfigState.config = DASHBOARD_CONFIG;
    appState.timeRange = '24h';
    authState.value = {
      status: 'authenticated',
      user: makeUser(),
      permissions: makeUser().permissions,
      refreshMe: vi.fn(),
    };
  });

  afterEach(() => {
    client.defaults.adapter = originalAdapter;
  });

  // ── URL Serialization & API Contract (B02, B06) ──────────────────────────
  describe('API client multi-system serialization (B02 / B06)', () => {
    test('serializeParams encodes systemKeys as repeated query params without brackets or commas', () => {
      const qs = serializeParams({
        from: '2026-12-24T10:00:00Z',
        systemKeys: ['sys-a', 'sys-b'],
      });
      expect(qs).toBe('from=2026-12-24T10%3A00%3A00Z&systemKeys=sys-a&systemKeys=sys-b');
      expect(qs).not.toContain('systemKeys[]');
      expect(qs).not.toContain('sys-a,sys-b');
    });

    test('appendScopeParams deduplicates, sorts, never mixes systemKey and systemKeys, never emits empty systemKeys', () => {
      expect(appendScopeParams({ page: 0 }, { systemKeys: ['sys-b', 'sys-a', 'sys-a'], systemKey: 'sys-x' }))
        .toEqual({ page: 0, systemKeys: ['sys-a', 'sys-b'] });

      expect(appendScopeParams({ page: 0 }, { systemKey: 'sys-b', systemKeys: [] }))
        .toEqual({ page: 0, systemKey: 'sys-b' });

      expect(appendScopeParams({ page: 0 }, { systemKey: '', systemKeys: [] }))
        .toEqual({ page: 0 });
    });

    test('GET endpoints serialize repeated systemKeys=A&systemKeys=B and omit both in all mode', async () => {
      await fetchSessions({ page: 0, systemKeys: ['sys-b', 'sys-a'] });
      let cfg = adapter.mock.calls.at(-1)[0];
      expect(cfg.params.systemKeys).toEqual(['sys-a', 'sys-b']);
      expect(cfg.params.systemKey).toBeUndefined();
      expect(client.getUri(cfg)).toContain('systemKeys=sys-a&systemKeys=sys-b');

      await fetchTraces({ systemKeys: ['sys-a', 'sys-b'] });
      cfg = adapter.mock.calls.at(-1)[0];
      expect(cfg.params.systemKeys).toEqual(['sys-a', 'sys-b']);
      expect(cfg.params.systemKey).toBeUndefined();

      await fetchLogs({ systemKeys: ['sys-a', 'sys-b'] });
      cfg = adapter.mock.calls.at(-1)[0];
      expect(cfg.params.systemKeys).toEqual(['sys-a', 'sys-b']);
      expect(cfg.params.systemKey).toBeUndefined();

      await fetchMetricQuery({ metricId: 'RUN-001', systemKeys: ['sys-a', 'sys-b'] });
      cfg = adapter.mock.calls.at(-1)[0];
      expect(cfg.url).toBe('/metrics/query');
      expect(cfg.params.systemKeys).toEqual(['sys-a', 'sys-b']);

      await fetchMetricHistory({ metricId: 'RUN-001', systemKeys: ['sys-a', 'sys-b'] });
      cfg = adapter.mock.calls.at(-1)[0];
      expect(cfg.url).toBe('/metrics/history');
      expect(cfg.params.systemKeys).toEqual(['sys-a', 'sys-b']);

      await fetchMetricTrend({ metricId: 'RUN-001', systemKeys: ['sys-a', 'sys-b'] });
      cfg = adapter.mock.calls.at(-1)[0];
      expect(cfg.url).toBe('/metrics/trend');
      expect(cfg.params.systemKeys).toEqual(['sys-a', 'sys-b']);

      await fetchInsightSnapshot({ range: '24h', systemKeys: ['sys-a', 'sys-b'] });
      cfg = adapter.mock.calls.at(-1)[0];
      expect(cfg.params.systemKeys).toEqual(['sys-a', 'sys-b']);

      await fetchInsightTab('quality', { range: '24h', snapshotId: 's1', systemKeys: ['sys-a', 'sys-b'] });
      cfg = adapter.mock.calls.at(-1)[0];
      expect(cfg.params.systemKeys).toEqual(['sys-a', 'sys-b']);

      // all mode omits both
      await fetchLogs({ page: 0 });
      cfg = adapter.mock.calls.at(-1)[0];
      expect(cfg.params.systemKey).toBeUndefined();
      expect(cfg.params.systemKeys).toBeUndefined();
    });

    test('POST endpoints (/metrics/query/batch, /metrics/export, /ai/insights/v2/refresh) send systemKeys array in subset mode', async () => {
      await fetchMetricBatch({
        metricIds: ['USG-002'],
        from: '2026-12-24T10:00:00Z',
        to: '2026-12-24T10:05:00Z',
        systemKeys: ['sys-b', 'sys-a', 'sys-a'],
      });
      let cfg = adapter.mock.calls.at(-1)[0];
      expect(JSON.parse(cfg.data)).toMatchObject({
        metricIds: ['USG-002'],
        systemKeys: ['sys-a', 'sys-b'],
      });
      expect(JSON.parse(cfg.data).systemKey).toBeUndefined();

      await exportMetrics({
        metricIds: ['USG-002'],
        from: '2026-12-24T10:00:00Z',
        to: '2026-12-24T10:05:00Z',
        systemKeys: ['sys-b', 'sys-a'],
      });
      cfg = adapter.mock.calls.at(-1)[0];
      expect(cfg.url).toBe('/metrics/export');
      expect(JSON.parse(cfg.data).systemKeys).toEqual(['sys-a', 'sys-b']);

      await refreshInsightSnapshot({ range: '24h', systemKeys: ['sys-b', 'sys-a'] });
      cfg = adapter.mock.calls.at(-1)[0];
      expect(cfg.url).toBe('/ai/insights/v2/refresh');
      expect(cfg.params.systemKeys).toEqual(['sys-a', 'sys-b']);
      expect(JSON.parse(cfg.data)).toEqual({ systemKeys: ['sys-a', 'sys-b'] });
    });
  });

  // ── B01: Dropdown options A, B, all, no C ────────────────────────────────
  test('B01: dropdown shows All, A, B (never unauthorized C); selecting B narrows to single B', () => {
    function Probe() {
      const scope = useSystemScope();
      return (
        <div>
          <SystemScopeSelector />
          <output data-testid="mode">{scope.mode}</output>
          <output data-testid="expected">{scope.expectedSystems.join(',')}</output>
        </div>
      );
    }

    render(
      <MemoryRouter initialEntries={['/dashboard']}>
        <SystemScopeProvider>
          <Probe />
        </SystemScopeProvider>
      </MemoryRouter>,
    );

    expect(screen.getByTestId('mode')).toHaveTextContent('all');
    expect(screen.getByTestId('expected')).toHaveTextContent('sys-a,sys-b');
    expect(screen.getByTestId('system-scope-select')).toHaveTextContent('全部授权系统 · 2 个');

    fireEvent.click(screen.getByTestId('system-scope-select'));
    expect(screen.getByTestId('scope-option-all')).toBeInTheDocument();
    expect(screen.getByTestId('scope-item-sys-a')).toHaveTextContent('手机银行');
    expect(screen.getByTestId('scope-item-sys-b')).toHaveTextContent('信用卡');
    expect(screen.queryByTestId('scope-item-sys-c')).toBeNull();

    // Uncheck A, keep only B, confirm -> single mode B
    fireEvent.click(screen.getByTestId('scope-checkbox-sys-a'));
    fireEvent.click(screen.getByTestId('scope-confirm-btn'));

    expect(screen.getByTestId('mode')).toHaveTextContent('single');
    expect(screen.getByTestId('expected')).toHaveTextContent('sys-b');
    expect(screen.getByTestId('system-scope-select')).toHaveTextContent('信用卡');
  });

  // ── B03: Non-rollup system labeled & selectable; empty rollup prompts re-select ──
  test('B03: non-rollup system is tagged and explicitly selectable; empty rollup blocks queries without unrestricted call', async () => {
    const userWithBExcluded = makeUser({
      rollupSystemKeys: ['sys-a'],
      rollupSystemsByPermission: {
        OBS_DASHBOARD_READ: ['sys-a'],
        OBS_METRICS_READ: ['sys-a'],
        OBS_LOG_READ: ['sys-a'],
      },
    });
    authState.value = { status: 'authenticated', user: userWithBExcluded, refreshMe: vi.fn() };

    function Probe() {
      const q = useScopedQuery({ permissionCode: 'OBS_METRICS_READ' });
      return (
        <div>
          <SystemScopeSelector />
          <output data-testid="mode">{q.mode}</output>
          <output data-testid="ready">{String(q.ready)}</output>
          <output data-testid="expected">{q.expectedSystems.join(',')}</output>
        </div>
      );
    }

    const view = render(
      <MemoryRouter initialEntries={['/catalog']}>
        <SystemScopeProvider>
          <Probe />
        </SystemScopeProvider>
      </MemoryRouter>,
    );

    // Dynamic all excludes B
    expect(screen.getByTestId('mode')).toHaveTextContent('all');
    expect(screen.getByTestId('expected')).toHaveTextContent('sys-a');

    // Open dropdown: B is tagged "不计入默认汇总" and explicitly selectable
    fireEvent.click(screen.getByTestId('system-scope-select'));
    expect(screen.getByTestId('scope-non-rollup-sys-b')).toHaveTextContent('不计入默认汇总');
    fireEvent.click(screen.getByTestId('scope-checkbox-sys-b'));
    fireEvent.click(screen.getByTestId('scope-confirm-btn'));

    expect(screen.getByTestId('mode')).toHaveTextContent('subset');
    expect(screen.getByTestId('expected')).toHaveTextContent('sys-a,sys-b');

    // Now disable rollup for ALL systems -> empty rollup prompts re-select, fires ZERO queries
    const userEmptyRollup = makeUser({
      rollupSystemKeys: [],
      rollupSystemsByPermission: {
        OBS_DASHBOARD_READ: [],
        OBS_METRICS_READ: [],
        OBS_LOG_READ: [],
      },
      rollupRevision: 9,
    });
    authState.value = { status: 'authenticated', user: userEmptyRollup, refreshMe: vi.fn() };
    view.unmount();

    const logCallsBefore = adapter.mock.calls.length;
    render(
      <MemoryRouter initialEntries={['/logs']}>
        <SystemScopeProvider>
          <SystemScopeSelector />
          <LogViewerPage />
        </SystemScopeProvider>
      </MemoryRouter>,
    );

    expect(screen.getByTestId('system-scope-warning')).toBeInTheDocument();
    await waitFor(() => expect(screen.getByText(/请重新选择系统范围|请显式选择系统范围/)).toBeInTheDocument());
    expect(adapter.mock.calls.length).toBe(logCallsBefore);

    // Dynamic all option is disabled with explanation
    fireEvent.click(screen.getByTestId('system-scope-select'));
    expect(screen.getByTestId('scope-option-all')).toBeDisabled();
    expect(screen.getByTestId('scope-empty-rollup-hint')).toBeInTheDocument();
  });

  // ── B04: Dynamic all gains C while manual snapshot subset stays A+B ──────
  test('B04: dynamic all picks up newly added C, while manual snapshot subset stays [A, B]; indeterminate & empty guard work', () => {
    const initialUser = makeUser();
    authState.value = { status: 'authenticated', user: initialUser, refreshMe: vi.fn() };

    function Probe() {
      const q = useScopedQuery({ permissionCode: 'OBS_METRICS_READ' });
      return (
        <div>
          <SystemScopeSelector />
          <output data-testid="mode">{q.mode}</output>
          <output data-testid="expected">{q.expectedSystems.join(',')}</output>
          <output data-testid="scope-params">{JSON.stringify(q.scopeParams)}</output>
        </div>
      );
    }

    const view = render(
      <MemoryRouter initialEntries={['/catalog']}>
        <SystemScopeProvider>
          <Probe />
        </SystemScopeProvider>
      </MemoryRouter>,
    );

    // 1. Open dropdown, test indeterminate state & empty confirm disabled
    fireEvent.click(screen.getByTestId('system-scope-select'));
    const selectAllCheckbox = screen.getByTestId('scope-select-all-checkbox');
    expect(selectAllCheckbox.checked).toBe(true);
    expect(selectAllCheckbox.indeterminate).toBe(false);

    // Uncheck A -> indeterminate becomes true!
    fireEvent.click(screen.getByTestId('scope-checkbox-sys-a'));
    expect(selectAllCheckbox.indeterminate).toBe(true);

    // Uncheck B too -> 0 selected, Confirm button MUST be disabled!
    fireEvent.click(screen.getByTestId('scope-checkbox-sys-b'));
    expect(selectAllCheckbox.checked).toBe(false);
    expect(selectAllCheckbox.indeterminate).toBe(false);
    expect(screen.getByTestId('scope-confirm-btn')).toBeDisabled();

    // Click "全选当前" -> selects A+B as manual snapshot -> Confirm -> mode='subset'
    fireEvent.click(selectAllCheckbox);
    expect(screen.getByTestId('scope-confirm-btn')).not.toBeDisabled();
    fireEvent.click(screen.getByTestId('scope-confirm-btn'));

    expect(screen.getByTestId('mode')).toHaveTextContent('subset');
    expect(screen.getByTestId('expected')).toHaveTextContent('sys-a,sys-b');
    expect(screen.getByTestId('scope-params')).toHaveTextContent('{"systemKeys":["sys-a","sys-b"]}');

    // 2. Now backend adds newly authorized & rollup-enabled system C!
    const userWithC = makeUser({
      readableSystemKeys: ['sys-a', 'sys-b', 'sys-c'],
      rollupSystemKeys: ['sys-a', 'sys-b', 'sys-c'],
      systemScopeRevision: 'rev-2',
      accessRevision: 11,
      effectiveSystemsByPermission: {
        OBS_METRICS_READ: ['sys-a', 'sys-b', 'sys-c'],
      },
      rollupSystemsByPermission: {
        OBS_METRICS_READ: ['sys-a', 'sys-b', 'sys-c'],
      },
    });
    authState.value = { status: 'authenticated', user: userWithC, refreshMe: vi.fn() };
    view.rerender(
      <MemoryRouter initialEntries={['/catalog']}>
        <SystemScopeProvider>
          <Probe />
        </SystemScopeProvider>
      </MemoryRouter>,
    );

    // Manual snapshot MUST remain strictly [sys-a, sys-b] (does NOT expand to C!)
    expect(screen.getByTestId('mode')).toHaveTextContent('subset');
    expect(screen.getByTestId('expected')).toHaveTextContent('sys-a,sys-b');

    // 3. Reset to dynamic all -> immediately picks up [sys-a, sys-b, sys-c]!
    fireEvent.click(screen.getByTestId('system-scope-select'));
    fireEvent.click(screen.getByTestId('scope-reset-btn'));
    expect(screen.getByTestId('mode')).toHaveTextContent('all');
    expect(screen.getByTestId('expected')).toHaveTextContent('sys-a,sys-b,sys-c');
    expect(screen.getByTestId('scope-params')).toHaveTextContent('{}');
  });

  // ── B11: Slow A+B response + late error after switching to B are dropped ─
  test('B11: slow A+B response and late A+B error after switching to B are completely dropped with zero flash', async () => {
    let resolveSlowAB;
    let rejectSlowABError;
    let batchCallCount = 0;

    adapter.mockImplementation((config) => {
      if (config.url === '/metrics/catalog') {
        return Promise.resolve({
          config,
          status: 200,
          statusText: 'OK',
          headers: {},
          data: { code: 0, message: 'OK', data: DASHBOARD_CATALOG },
        });
      }
      if (config.url === '/metrics/clock-skew-rejections') {
        return Promise.resolve({
          config,
          status: 200,
          statusText: 'OK',
          headers: {},
          data: { code: 0, message: 'OK', data: { count: 0, sourceStatus: 'FRESH' } },
        });
      }
      if (config.url === '/metrics/query/batch') {
        batchCallCount += 1;
        const body = JSON.parse(config.data);
        if (batchCallCount === 1) {
          // Slow A+B request
          return new Promise((resolve, reject) => {
            resolveSlowAB = resolve;
            rejectSlowABError = reject;
          });
        }
        // Fast B-only request
        return Promise.resolve({
          config,
          status: 200,
          statusText: 'OK',
          headers: {},
          data: {
            code: 0,
            message: 'OK',
            meta: { applied_systems: [body.systemKey], scope_kind: 'SYSTEM', access_revision: 10, rollup_revision: 2 },
            data: {
              'USG-002': {
                status: 'FRESH',
                points: [{ timestamp: '2026-12-24T10:00:00Z', value: 77, tags: {} }],
              },
            },
          },
        });
      }
      return Promise.resolve({ config, status: 200, statusText: 'OK', headers: {}, data: { code: 0, data: {} } });
    });

    function Switcher() {
      const scope = useSystemScope();
      return <button data-testid="switch-to-b" onClick={() => scope.selectSystem('sys-b')}>switch-b</button>;
    }

    render(
      <MemoryRouter initialEntries={['/dashboard']}>
        <SystemScopeProvider>
          <Switcher />
          <DashboardPage />
        </SystemScopeProvider>
      </MemoryRouter>,
    );

    await waitFor(() => expect(batchCallCount).toBe(1));

    // Switch to B while A+B is still in flight
    fireEvent.click(screen.getByTestId('switch-to-b'));
    expect(await screen.findByText('77')).toBeInTheDocument();

    // Now the old slow A+B response finally arrives with value 999 -> MUST be dropped!
    await act(async () => {
      resolveSlowAB({
        config: { url: '/metrics/query/batch', includeMeta: true },
        status: 200,
        statusText: 'OK',
        headers: {},
        data: {
          code: 0,
          message: 'OK',
          meta: { applied_systems: ['sys-a', 'sys-b'], scope_kind: 'AUTHORIZED_SET', access_revision: 10 },
          data: {
            'USG-002': {
              status: 'FRESH',
              points: [{ timestamp: '2026-12-24T10:00:00Z', value: 999, tags: {} }],
            },
          },
        },
      });
    });

    expect(screen.getByText('77')).toBeInTheDocument();
    expect(screen.queryByText('999')).toBeNull();

    // Also verify fetchWithScopeValidation drops late errors from superseded generation
    let current = true;
    const lateErrorPromise = fetchWithScopeValidation(
      () => new Promise((_, reject) => {
        setTimeout(() => reject(new Error('late network error from A+B')), 5);
      }),
      {
        expectedSystems: ['sys-a', 'sys-b'],
        expectedAccessRevision: 10,
        isCurrent: () => current,
      },
    );
    current = false;
    await expect(lateErrorPromise).rejects.toMatchObject({ name: 'AbortError' });
    expect(typeof rejectSlowABError).toBe('function');
  });

  // ── B12: applied_systems OR access_revision mismatch discards batch & refreshes ──
  test('B12: access_revision mismatch or applied_systems mismatch refreshes scope and throws OBS_SCOPE_MISMATCH', async () => {
    const refreshScope = vi.fn(async () => {});

    // 1. applied_systems matches ['sys-b'], but access_revision is stale (9 vs expected 10)
    const staleRevAttempt = vi.fn(async () => ({
      data: { value: 123 },
      meta: { applied_systems: ['sys-b'], access_revision: 9, rollup_revision: 2 },
    }));

    await expect(fetchWithScopeValidation(staleRevAttempt, {
      expectedSystems: ['sys-b'],
      expectedAccessRevision: 10,
      expectedRollupRevision: 2,
      refreshScope,
    })).rejects.toMatchObject({
      code: 'OBS_SCOPE_MISMATCH',
      expectedAccessRevision: 10,
      actualAccessRevision: 9,
    });
    expect(refreshScope).toHaveBeenCalledTimes(1);
    expect(staleRevAttempt).toHaveBeenCalledTimes(2);

    // 2. applied_systems tampered from B to A+B (camelCase insight meta also supported)
    const refreshScope2 = vi.fn(async () => {});
    const tamperedAttempt = vi.fn(async () => ({
      data: { value: 456 },
      meta: { appliedSystems: ['sys-a', 'sys-b'], accessRevision: 10, rollupRevision: 2 },
    }));

    await expect(fetchWithScopeValidation(tamperedAttempt, {
      expectedSystems: ['sys-b'],
      expectedAccessRevision: 10,
      expectedRollupRevision: 2,
      refreshScope: refreshScope2,
    })).rejects.toMatchObject({
      code: 'OBS_SCOPE_MISMATCH',
      expectedSystems: ['sys-b'],
      appliedSystems: ['sys-a', 'sys-b'],
    });
    expect(refreshScope2).toHaveBeenCalledTimes(1);
  });

  // ── B13: Account switch completely resets selection & increments generation ──
  test('B13: switching accounts resets previous selection and increments generation', () => {
    const userAlpha = makeUser({ id: 'u-alpha', username: 'alpha' });
    authState.value = { status: 'authenticated', user: userAlpha, refreshMe: vi.fn() };

    let latestScope;
    function Probe() {
      latestScope = useSystemScope();
      return (
        <div>
          <output data-testid="mode">{latestScope.mode}</output>
          <output data-testid="selected-keys">{latestScope.selectedSystemKeys.join(',')}</output>
          <output data-testid="gen">{latestScope.generation}</output>
        </div>
      );
    }

    const view = render(
      <SystemScopeProvider>
        <Probe />
      </SystemScopeProvider>,
    );

    act(() => {
      latestScope.selectSubset(['sys-a', 'sys-b']);
    });
    expect(screen.getByTestId('mode')).toHaveTextContent('subset');
    expect(screen.getByTestId('selected-keys')).toHaveTextContent('sys-a,sys-b');
    const genBefore = Number(screen.getByTestId('gen').textContent);

    // Switch to account Beta who only has sys-b
    const userBeta = makeUser({
      id: 'u-beta',
      username: 'beta',
      readableSystemKeys: ['sys-b'],
      rollupSystemKeys: ['sys-b'],
      systemScopeRevision: 'rev-beta',
      accessRevision: 20,
      effectiveSystemsByPermission: { OBS_DASHBOARD_READ: ['sys-b'], OBS_METRICS_READ: ['sys-b'] },
      rollupSystemsByPermission: { OBS_DASHBOARD_READ: ['sys-b'], OBS_METRICS_READ: ['sys-b'] },
    });
    authState.value = { status: 'authenticated', user: userBeta, refreshMe: vi.fn() };
    view.rerender(
      <SystemScopeProvider>
        <Probe />
      </SystemScopeProvider>,
    );

    expect(screen.getByTestId('mode')).toHaveTextContent('all');
    expect(screen.getByTestId('selected-keys')).toHaveTextContent('');
    expect(Number(screen.getByTestId('gen').textContent)).toBe(genBefore + 1);
    expect(latestScope.expectedSystems).toEqual(['sys-b']);
  });

  // ── B16: Dashboard A+B -> Logs page (only A authorized) -> selection-required, no query ──
  test('B16: navigating from Dashboard (A+B) to Logs (only A authorized) enters selection-required, blocks fetchLogs, and restricts selector to A', async () => {
    const crossPermUser = makeUser({
      effectiveSystemsByPermission: {
        OBS_DASHBOARD_READ: ['sys-a', 'sys-b'],
        OBS_METRICS_READ: ['sys-a', 'sys-b'],
        OBS_LOG_READ: ['sys-a'],
      },
      rollupSystemsByPermission: {
        OBS_DASHBOARD_READ: ['sys-a', 'sys-b'],
        OBS_METRICS_READ: ['sys-a', 'sys-b'],
        OBS_LOG_READ: ['sys-a'],
      },
    });
    authState.value = { status: 'authenticated', user: crossPermUser, refreshMe: vi.fn() };

    const logCallsBefore = adapter.mock.calls.length;

    render(
      <MemoryRouter initialEntries={['/logs']}>
        <SystemScopeProvider>
          <SelectSubsetDriver keys={['sys-a', 'sys-b']} />
          <SystemScopeSelector />
          <LogViewerPage />
        </SystemScopeProvider>
      </MemoryRouter>,
    );

    // Selector shows mismatch warning and ONLY offers sys-a on /logs
    expect(await screen.findByTestId('system-scope-warning')).toHaveTextContent('当前页无权访问已选系统，请重新选择');
    expect(screen.getByText(/当前选中的系统包含本页无权访问的范围/)).toBeInTheDocument();

    // Zero /logs requests were fired (no silent widening to all, no B leakage!)
    const logRequests = adapter.mock.calls.slice(logCallsBefore).filter((call) => call[0].url === '/logs');
    expect(logRequests).toHaveLength(0);

    // Dropdown on /logs only lists sys-a, never sys-b
    fireEvent.click(screen.getByTestId('system-scope-select'));
    expect(screen.getByTestId('scope-item-sys-a')).toBeInTheDocument();
    expect(screen.queryByTestId('scope-item-sys-b')).toBeNull();

    // Explicitly selecting sys-a resolves the mismatch and fires /logs with systemKey=sys-a
    fireEvent.click(screen.getByTestId('scope-checkbox-sys-a'));
    fireEvent.click(screen.getByTestId('scope-confirm-btn'));

    await waitFor(() => {
      const calls = adapter.mock.calls.filter((call) => call[0].url === '/logs');
      expect(calls.length).toBeGreaterThan(0);
      expect(calls.at(-1)[0].params.systemKey).toBe('sys-a');
      expect(calls.at(-1)[0].params.systemKeys).toBeUndefined();
    });
  });

  test('useScopedQuery hook directly reports OPERATION_SCOPE_MISMATCH for B16', () => {
    const crossPermUser = makeUser({
      effectiveSystemsByPermission: {
        OBS_DASHBOARD_READ: ['sys-a', 'sys-b'],
        OBS_METRICS_READ: ['sys-a', 'sys-b'],
        OBS_LOG_READ: ['sys-a'],
      },
      rollupSystemsByPermission: {
        OBS_DASHBOARD_READ: ['sys-a', 'sys-b'],
        OBS_METRICS_READ: ['sys-a', 'sys-b'],
        OBS_LOG_READ: ['sys-a'],
      },
    });
    authState.value = { status: 'authenticated', user: crossPermUser, refreshMe: vi.fn() };

    const wrapper = ({ children }) => (
      <SystemScopeProvider>
        <SelectSubsetDriver keys={['sys-a', 'sys-b']} />
        {children}
      </SystemScopeProvider>
    );

    const { result } = renderHook(() => useScopedQuery({ permissionCode: 'OBS_LOG_READ' }), { wrapper });
    expect(result.current.ready).toBe(false);
    expect(result.current.mode).toBe('selection-required');
    expect(result.current.selectionInvalidReason).toBe('OPERATION_SCOPE_MISMATCH');
    expect(result.current.allowedSystemsForPage).toEqual(['sys-a']);
    expect(result.current.scopeParams).toEqual({});
  });
});
