import { useCallback, useEffect, useRef, useState } from 'react';
import { fetchMetricBatch, fetchMetricCatalog } from '../../api/client';
import useGlobalRefresh from '../../hooks/useGlobalRefresh';
import { fetchWithScopeValidation, useScopedQuery } from '../../hooks/useScopedQuery';
import { normalizeCatalogPayload, rangeToQuery, withQuerySystemKey } from './metricMonitorModel';

const EMPTY_RESULTS = Object.freeze({});

function unavailableResults(metricIds) {
  return Object.fromEntries(metricIds.map((metricId) => [metricId, {
    metricId,
    points: [],
    status: 'UNAVAILABLE',
    source: 'batch-api',
    sourceUpdatedAt: null,
    freshnessSeconds: -1,
    thresholdStatus: 'UNKNOWN',
  }]));
}

function completeResults(metricIds, payload, query, systemKey) {
  const received = withQuerySystemKey(payload && typeof payload === 'object' ? payload : {}, systemKey);
  const fallback = withQuerySystemKey(unavailableResults(metricIds), systemKey);
  return Object.fromEntries(metricIds.map((metricId) => [
    metricId,
    metricId === 'RUN-005' ? {
      ...(received[metricId] || fallback[metricId]),
      rangeSummaryQuery: { from: query.from, to: query.to, systemKey: systemKey || null },
    } : received[metricId] || fallback[metricId],
  ]));
}

export default function useMetricMonitorData(rangeKey, fixedWindow = null) {
  const {
    ready, mode, systemKey, scopeParams, scopeGeneration, validateScope,
    expectedSystems, expectedAccessRevision, expectedRollupRevision,
    selectionInvalidReason, scope, isCurrent,
  } = useScopedQuery({ permissionCode: 'OBS_METRICS_READ' });
  const [catalogState, setCatalogState] = useState({
    catalogVersion: null,
    sourceSha256: null,
    metrics: [],
  });
  const [catalogLoaded, setCatalogLoaded] = useState(false);
  const [batch, setBatch] = useState(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);
  const [refreshToken, setRefreshToken] = useState(0);
  const batchAbortRef = useRef(null);
  // Share only the catalog promise within this mount, never metric data across scopes.
  const catalogRequest = useRef(null);
  const queryKey = `${scopeGeneration}:${fixedWindow ? `${fixedWindow.from}/${fixedWindow.to}/${fixedWindow.step}` : rangeKey}`;
  const visibleBatch = ready && batch?.queryKey === queryKey ? batch : null;

  const refresh = useCallback(() => setRefreshToken((token) => token + 1), []);

  useEffect(() => {
    let active = true;
    setLoading(true);
    catalogRequest.current ??= fetchMetricCatalog({ includeLow: true, envelope: true });
    catalogRequest.current
      .then((payload) => {
        if (!active) return;
        setCatalogState(normalizeCatalogPayload(payload));
        setCatalogLoaded(true);
      })
      .catch(() => {
        if (!active) return;
        setError('指标目录加载失败，请检查观测后端。');
        setCatalogLoaded(true);
        setLoading(false);
      });
    return () => { active = false; };
  }, []);

  useEffect(() => {
    const metricIds = catalogState.metrics.map((entry) => entry.metricId);
    if (!catalogLoaded || metricIds.length === 0) {
      if (catalogLoaded) setLoading(false);
      return undefined;
    }
    // L8 §N.10.1 规则1/4 + B03/B16：目录是全局字典照常加载；批量查询受共享范围门控。
    if (!ready) {
      batchAbortRef.current?.abort();
      setBatch(null);
      setError(mode === 'none'
        ? '尚未获系统授权，指标批量查询已停用。'
        : mode === 'selection-required'
          ? (selectionInvalidReason === 'OPERATION_SCOPE_MISMATCH'
            ? '当前选中的系统包含本页无权访问的范围，请重新选择系统范围。'
            : selectionInvalidReason === 'EMPTY_ROLLUP'
              ? '当前没有计入默认汇总的系统，请显式选择系统范围。'
              : '当前选中的系统已不在授权范围内，请重新选择系统范围。')
          : '系统范围尚未就绪，指标批量查询暂未开始。');
      setLoading(false);
      return undefined;
    }
    batchAbortRef.current?.abort();
    const controller = new AbortController();
    batchAbortRef.current = controller;
    const query = fixedWindow ?? rangeToQuery(rangeKey, new Date());
    setBatch(previous => previous?.queryKey === queryKey ? previous : null);
    setLoading(true);
    setError(null);
    // L8 §N.10.1 规则2/5 + B11/B12：all/single/subset 从共享范围取数 + applied_systems/修订号校验。
    fetchWithScopeValidation(
      () => fetchMetricBatch({
        metricIds,
        ...query,
        ...scopeParams,
        ...(validateScope ? { includeMeta: true } : {}),
        signal: controller.signal,
      }),
      {
        expectedSystems,
        expectedAccessRevision,
        expectedRollupRevision,
        refreshScope: scope.refreshScope,
        validate: validateScope,
        isCurrent: () => !controller.signal.aborted && isCurrent(scopeGeneration),
      },
    )
      .then((payload) => {
        if (controller.signal.aborted || !isCurrent(scopeGeneration)) return;
        setBatch({
          queryKey,
          results: completeResults(metricIds, validateScope ? payload.data : payload, query, systemKey),
          lastRefresh: new Date(),
        });
      })
      .catch((err) => {
        if (controller.signal.aborted || !isCurrent(scopeGeneration) || err?.name === 'AbortError') return;
        setBatch(previous => ({
          queryKey,
          results: unavailableResults(metricIds),
          lastRefresh: previous?.queryKey === queryKey ? previous.lastRefresh : null,
        }));
        setError(err?.message || '指标批量查询失败，当前卡片均标记为不可用。');
      })
      .finally(() => {
        if (!controller.signal.aborted && isCurrent(scopeGeneration)) setLoading(false);
      });
    return () => { controller.abort(); };
    // scopeGeneration 进依赖：generation 变化强制重取；scope 只取 refreshScope（稳定）。
  }, [catalogLoaded, catalogState.metrics, rangeKey, fixedWindow, queryKey, refreshToken, ready, mode, systemKey, scopeParams, scopeGeneration, validateScope, expectedSystems, expectedAccessRevision, expectedRollupRevision, selectionInvalidReason, scope.refreshScope, isCurrent]);

  useGlobalRefresh(refresh);

  return {
    ...catalogState,
    results: visibleBatch?.results ?? EMPTY_RESULTS,
    loading: loading || (ready && catalogLoaded && catalogState.metrics.length > 0 && !visibleBatch),
    error,
    lastRefresh: visibleBatch?.lastRefresh ?? null,
    refresh,
  };
}
