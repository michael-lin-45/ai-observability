import React, { useEffect, useState } from 'react';
import { fetchMetricBatch } from '../api/client';
import { useI18n } from '../i18n/I18nProvider';
import { useScopedQuery, fetchWithScopeValidation } from '../hooks/useScopedQuery';
import { metricEvidenceWindow } from '../lib/metricDisplayWindow';

const labels = {
  'RUN-011': ['输入 Token', 'Input tokens'],
  'RUN-012': ['输出 Token', 'Output tokens'],
  'RUN-014': ['总 Token', 'Total tokens'],
  'RUN-024': ['每轮有效提问', 'Tokens per eligible turn'],
  'REL-016': ['全部受理', 'All accepted requests'],
  'REL-001': ['分钟峰值 (req/s)', 'Peak minute (req/s)'],
};
const ids = Object.keys(labels);

export function FixedBatchPanel({ results }) {
  const { locale } = useI18n();
  const en = locale === 'en-US';
  const fixed = ids.map(id => results?.[id]).filter(r => r?.source?.startsWith('fixed-batch/'));
  if (!fixed.length) return null;
  const summary = fixed.find(r => r.rangeSummary)?.rangeSummary;
  const same = summary && fixed.length === ids.length && fixed.every(r => {
    const s = r.rangeSummary;
    return r.source === summary.source && (!s || ['source', 'systemKey', 'from', 'to', 'sourceUpdatedAt']
      .every(k => s[k] === summary[k]));
  });
  if (!same) return <div role="status">{en ? 'No consistent closed batch for this scope and window.' : '当前范围和窗口没有可核对的同版闭桶。'}</div>;
  const time = iso => new Date(iso).toISOString().replace('.000Z', 'Z');
  return (
    <section data-testid="fixed-batch" style={{ padding: 16, background: '#fff', border: '1px solid #cbdedb', borderRadius: 10 }}>
      <strong>{en ? 'Closed buckets · verified facts' : '闭桶核对 · 已核事实'}</strong>
      <div style={{ margin: '6px 0', fontSize: 12, color: '#455969', overflowWrap: 'anywhere' }}>
        {summary.systemKey} · metric_fact · {summary.source} · UTC ({time(summary.from)}, {time(summary.to)}]
        <br />{en ? 'As of' : '截止'} {time(summary.sourceUpdatedAt)} · {en ? '5-minute coverage' : '五分钟覆盖'}
        {summary.state === 'PARTIAL' && (en ? ' · Open bucket excluded' : ' · 开桶尚未结算，已排除')}
        {summary.source.endsWith('/main') && (en ? ' · Main answers only' : ' · 仅主答')}
      </div>
      <dl style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit,minmax(145px,1fr))', gap: 12, margin: '14px 0' }}>
        {ids.map(id => {
          const result = results[id];
          const s = result.rangeSummary;
          const valid = result.status === 'FRESH' && Number.isFinite(s?.value);
          return <div key={id} data-metric={id}>
            <dt style={{ fontSize: 12 }}>{labels[id][en ? 1 : 0]}</dt>
            <dd style={{ margin: 0, fontVariantNumeric: 'tabular-nums', fontWeight: 600, fontSize: valid ? 20 : 13 }}>
              {valid ? Number(s.value.toFixed(6))
                : result.status === 'WAITING_SOURCE' && id.startsWith('RUN-')
                  ? (en ? 'Incomplete usage' : '用量不完整')
                  : (en ? 'No evidence' : '缺少证据')}
            </dd>
            {valid && id === 'RUN-024' && <small>{s.sum} ÷ {s.count} {en ? 'eligible turns' : '轮有效提问'}</small>}
          </div>;
        })}
      </dl>
      <small>{en ? 'Trend estimates and model-call breakdowns are separate from these totals.' : '趋势暂估和模型调用明细单列，不计入上述合计。'}</small>
    </section>
  );
}

// The insight snapshot remains the source of model details. Only explicit evidence links
// request an independently scoped reconciliation, including on refresh and scope change.
export function InsightBatchEvidence({ version }) {
  const search = globalThis.location?.search || "";
  const params = new URLSearchParams(search);
  const window = metricEvidenceWindow({ from: params.get('evidenceFrom'), to: params.get('evidenceTo'), step: params.get('evidenceStep') });
  return window ? <EvidenceQuery window={window} version={version} /> : null;
}

function EvidenceQuery({ window: { from, to, step }, version }) {
  const { ready, systemKey, scopeGeneration, expectedSystems, scope, isCurrent } = useScopedQuery();
  const [response, setResponse] = useState(null);
  const key = JSON.stringify([scopeGeneration, systemKey, from, to, version]);
  useEffect(() => {
    if (!ready) return undefined;
    const controller = new AbortController();
    const current = () => !controller.signal.aborted && isCurrent(scopeGeneration);
    fetchWithScopeValidation(() => fetchMetricBatch({
      metricIds: ids, from, to, step, systemKey, includeMeta: true, signal: controller.signal,
    }), { expectedSystems, refreshScope: scope.refreshScope, validate: true, isCurrent: current })
      .then(({ data }) => { if (current()) setResponse({ key, data }); })
      .catch(() => { if (current()) setResponse(null); });
    return () => controller.abort();
  }, [ready, key, from, to, step, systemKey, scopeGeneration, expectedSystems, scope.refreshScope, isCurrent]);
  return ready && response?.key === key ? <FixedBatchPanel results={response.data} /> : null;
}
