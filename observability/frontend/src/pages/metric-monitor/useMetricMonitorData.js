import { useCallback, useEffect, useState } from 'react';
import { fetchMetricBatch, fetchMetricCatalog } from '../../api/client';
import { normalizeCatalogPayload, rangeToQuery } from './metricMonitorModel';

// 一次刷新最多查询 95 个 24h 序列，按分钟刷新以避免给 Prometheus 制造无意义的高频回放负载。
const AUTO_REFRESH_MS = import.meta.env.MODE === 'test' ? 0 : 60_000;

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

function completeResults(metricIds, payload) {
  const received = payload && typeof payload === 'object' ? payload : {};
  const fallback = unavailableResults(metricIds);
  return Object.fromEntries(metricIds.map((metricId) => [
    metricId,
    received[metricId] || fallback[metricId],
  ]));
}

export default function useMetricMonitorData(rangeKey) {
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
    let active = true;
    const query = rangeToQuery(rangeKey, new Date());
    setLoading(true);
    setError(null);
    fetchMetricBatch({ metricIds, ...query })
      .then((payload) => {
        if (!active) return;
        setResults(completeResults(metricIds, payload));
        setLastRefresh(new Date());
      })
      .catch(() => {
        if (!active) return;
        setResults(unavailableResults(metricIds));
        setError('指标批量查询失败，当前卡片均标记为不可用。');
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => { active = false; };
  }, [catalogLoaded, catalogState.metrics, rangeKey, refreshToken]);

  useEffect(() => {
    if (!AUTO_REFRESH_MS) return undefined;
    const timer = window.setInterval(refresh, AUTO_REFRESH_MS);
    return () => window.clearInterval(timer);
  }, [refresh]);

  return {
    ...catalogState,
    results,
    loading,
    error,
    lastRefresh,
    refresh,
  };
}
