import { useEffect, useState } from 'react';
import { fetchAgentPerformance } from '../api/client';
import { fetchWithScopeValidation, useScopedQuery } from './useScopedQuery';

export default function useInsightPerformance(window, dimension, refreshVersion) {
  const { ready, systemKey, scopeGeneration, expectedSystems, validateScope, isCurrent, scope } = useScopedQuery();
  const { from, to } = window || {};
  const [response, setResponse] = useState(null);
  const refreshScope = scope.refreshScope;
  const key = JSON.stringify([scopeGeneration, from, to, dimension, refreshVersion]);

  useEffect(() => {
    if (!ready || !from || !to) return;
    const controller = new AbortController();
    const current = () => !controller.signal.aborted && isCurrent(scopeGeneration);
    fetchWithScopeValidation(() => fetchAgentPerformance({
      from, to, dimension, systemKey, includeMeta: true, signal: controller.signal,
    }), { expectedSystems, refreshScope, validate: validateScope, isCurrent: current })
      .then(({ data }) => {
        if (current()) setResponse({
          key,
          rows: data?.tables?.[dimension] || [],
          pairedTimingRows: data?.pairedTimingRows,
          kpis: data?.kpis,
          usageByIntent: data?.usageByIntent || [],
          error: false,
        });
      })
      .catch(() => {
        if (current()) setResponse({ key, rows: [], error: true });
      });
    return () => controller.abort();
  }, [ready, from, to, dimension, key, systemKey, scopeGeneration, expectedSystems, validateScope, isCurrent, refreshScope]);

  return ready && response?.key === key ? response : { rows: [], loading: ready && Boolean(from && to) };
}
