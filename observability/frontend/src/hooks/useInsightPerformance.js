import { useEffect, useState } from 'react';
import { fetchAgentPerformance } from '../api/client';
import { fetchWithScopeValidation, useScopedQuery } from './useScopedQuery';

export default function useInsightPerformance(window, dimension, refreshVersion) {
  const {
    ready, scopeParams, scopeGeneration, expectedSystems,
    expectedAccessRevision, expectedRollupRevision, validateScope, isCurrent, scope,
  } = useScopedQuery({ permissionCode: 'OBS_INSIGHT_READ' });
  const { from, to } = window || {};
  const [response, setResponse] = useState(null);
  const refreshScope = scope.refreshScope;
  const dataKey = JSON.stringify([scopeGeneration, from, to, dimension]);
  const key = JSON.stringify([scopeGeneration, from, to, dimension, refreshVersion]);

  useEffect(() => {
    if (!ready || !from || !to) return;
    const controller = new AbortController();
    const current = () => !controller.signal.aborted && isCurrent(scopeGeneration);
    fetchWithScopeValidation(() => fetchAgentPerformance({
      from, to, dimension, ...scopeParams, includeMeta: true, signal: controller.signal,
    }), {
      expectedSystems,
      expectedAccessRevision,
      expectedRollupRevision,
      refreshScope,
      validate: validateScope,
      isCurrent: current,
    })
      .then(({ data }) => {
        if (current()) setResponse({
          key,
          dataKey,
          rows: data?.tables?.[dimension] || [],
          pairedTimingRows: data?.pairedTimingRows,
          kpis: data?.kpis,
          usageByIntent: data?.usageByIntent || [],
          error: false,
        });
      })
      .catch(() => {
        if (current()) setResponse({ key, dataKey, rows: [], error: true });
      });
    return () => controller.abort();
  }, [ready, from, to, dimension, key, dataKey, scopeParams, scopeGeneration, expectedSystems, expectedAccessRevision, expectedRollupRevision, validateScope, isCurrent, refreshScope]);

  if (!ready) return { rows: [], loading: false };
  if (response?.key === key) return response;
  if (response?.dataKey === dataKey) return { ...response, loading: Boolean(from && to) };
  return { rows: [], loading: Boolean(from && to) };
}
