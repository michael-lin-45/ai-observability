import { useCallback, useEffect, useRef, useState } from 'react';
import { fetchMetricBatch, fetchMetricCatalog } from '../../api/client';
import useGlobalRefresh from '../../hooks/useGlobalRefresh';
import { fetchWithScopeValidation, useScopedQuery } from '../../hooks/useScopedQuery';
import { normalizeCatalogPayload, rangeToQuery } from './metricMonitorModel';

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
  const received = payload && typeof payload === 'object' ? payload : {};
  const fallback = unavailableResults(metricIds);
  return Object.fromEntries(metricIds.map((metricId) => [
    metricId,
    metricId === 'RUN-005' ? {
      ...(received[metricId] || fallback[metricId]),
      rangeSummaryQuery: { from: query.from, to: query.to, systemKey: systemKey || null },
    } : received[metricId] || fallback[metricId],
  ]));
}

export default function useMetricMonitorData(rangeKey) {
  const {
    ready, mode, systemKey, scopeGeneration, validateScope, expectedSystems, scope, isCurrent,
  } = useScopedQuery();
  const [catalogState, setCatalogState] = useState({
    catalogVersion: null,
    sourceSha256: null,
    metrics: [],
  });
  const [catalogLoaded, setCatalogLoaded] = useState(false);
  const [results, setResults] = useState({});
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);
  const [lastRefresh, setLastRefresh] = useState(null);
  const [refreshToken, setRefreshToken] = useState(0);
  const batchAbortRef = useRef(null);

  const refresh = useCallback(() => setRefreshToken((token) => token + 1), []);

  useEffect(() => {
    let active = true;
    setLoading(true);
    fetchMetricCatalog({ includeLow: true, envelope: true })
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
    // L8 §N.10.1 规则1/4：目录是全局字典照常加载；批量查询受共享范围门控。
    if (!ready) {
      batchAbortRef.current?.abort();
      setResults({});
      setError(mode === 'none'
        ? '尚未获系统授权，指标批量查询已停用。'
        : mode === 'selection-required'
          ? '当前选中的系统已不在授权范围内，请重新选择系统范围。'
          : '系统范围尚未就绪，指标批量查询暂未开始。');
      setLoading(false);
      return undefined;
    }
    batchAbortRef.current?.abort();
    const controller = new AbortController();
    batchAbortRef.current = controller;
    const query = rangeToQuery(rangeKey, new Date());
    setLoading(true);
    setError(null);
    // L8 §N.10.1 规则2/5：single/all 从共享范围取数 + applied_systems 校验（legacy 不校验）。
    fetchWithScopeValidation(
      () => fetchMetricBatch({
        metricIds,
        ...query,
        ...(systemKey ? { systemKey } : {}),
        ...(validateScope ? { includeMeta: true } : {}),
        signal: controller.signal,
      }),
      {
        expectedSystems,
        refreshScope: scope.refreshScope,
        validate: validateScope,
        isCurrent: () => !controller.signal.aborted && isCurrent(scopeGeneration),
      },
    )
      .then((payload) => {
        if (controller.signal.aborted) return;
        setResults(completeResults(metricIds, validateScope ? payload.data : payload, query, systemKey));
        setLastRefresh(new Date());
      })
      .catch((err) => {
        if (controller.signal.aborted) return;
        setResults(unavailableResults(metricIds));
        setError(err?.message || '指标批量查询失败，当前卡片均标记为不可用。');
      })
      .finally(() => {
        if (!controller.signal.aborted) setLoading(false);
      });
    return () => { controller.abort(); };
    // scopeGeneration 进依赖：generation 变化强制重取；scope 只取 refreshScope（稳定）。
  }, [catalogLoaded, catalogState.metrics, rangeKey, refreshToken, ready, mode, systemKey, scopeGeneration, validateScope, expectedSystems, scope.refreshScope, isCurrent]);

  useGlobalRefresh(refresh);

  return {
    ...catalogState,
    results,
    loading,
    error,
    lastRefresh,
    refresh,
  };
}
