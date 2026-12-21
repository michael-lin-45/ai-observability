export const tabAnchors = {
  diagnosis: 'governed-current',
  accuracy: 'accuracy-tab',
  perf: 'agent-perf-tab',
  token: 'token-cost-tab',
  external: 'external-tab',
  funnel: 'funnel-tab',
  satisfaction: 'satisfaction-tab',
};

export const endpointFor = key => '/api/v1/ai/insights/v2/' +
  (key === 'diagnosis' ? 'overview' : 'tabs/' + key);

export function validTabEvidence(result) {
  const tabs = Object.keys(tabAnchors);
  if (!Array.isArray(result?.results) || result.results.length !== tabs.length ||
      result.apiTotal !== tabs.length || result.url !== 'http://127.0.0.1:18765/insight') return false;
  return tabs.every(key => {
    const entry = result.results.find(row => row?.key === key);
    return entry?.exists === true && entry.aligned === true && entry.panel === tabAnchors[key] &&
      Array.isArray(entry.api) && entry.api.length === 1 && entry.api[0] === '200 ' + endpointFor(key);
  });
}

export const requiredByCase = {
  'AIC-UI-02': ['real-scope-control-ab-a', 'snapshot-window-scope-aligned'],
  'AIC-UI-03': ['fixture-tagged-four-states:pending', 'error-not-downgraded-to-none',
    'auto-without-cards', 'fixture-tagged-four-states:none-vs-error'],
  'AIC-UI-04': ['real-refresh-control-global-refresh', 'late-arrival-six-events-requestid',
    'no-backfill-of-old-b', 'abort-accounted-separately'],
  'AIC-UI-05': ['real-logout-post', 'old-cookiejar-replay-401', 'relogin-clean-state', 'delayed-response-no-leak'],
};

// A missing result, a duplicate and a recorded NOT_RUN are all non-passing.
export function missingRequired(rows, cases = Object.keys(requiredByCase)) {
  return cases.flatMap(caseId => requiredByCase[caseId].filter(legId => {
    const found = rows.filter(r => r.caseId === caseId && r.legId === legId);
    return found.length !== 1 || found[0].status !== 'PASS';
  }).map(legId => caseId + '.' + legId));
}
