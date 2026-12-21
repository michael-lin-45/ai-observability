import React, { useMemo, useState } from 'react';
import Table from 'antd/es/table';
import { toIntentLabel } from '../services/confusionStats';
import { formatMetricValue } from '../services/insightAdapters';
import { formatBeijingTime } from '../utils/time';
import { localizeColumns, phrase } from '../i18n/phrases';
import { Panel } from './insightPresentation';

const STAGES = [
  ['RUN-006', '向量检索'],
  ['RUN-007', '结果重排'],
  ['RUN-008', '检索链路总耗时'],
  ['QLT-011', '检索空结果占比'],
];

export function ragScopeLabel(scope) {
  if (!scope) return '';
  return [
    scope.knowledge_base && phrase('知识库 {0}', [scope.knowledge_base]),
    scope.index && phrase('索引 {0}', [scope.index]),
    scope.rerank_model && phrase('重排模型 {0}', [scope.rerank_model]),
    scope.vector_store && phrase('向量库 {0}', [scope.vector_store]),
    scope.query_type && phrase('查询类型 {0}', [scope.query_type]),
    scope.intent && phrase('业务意图 {0}', [phrase(toIntentLabel(scope.intent))]),
    scope.modality && phrase('内容类型 {0}', [scope.modality]),
    scope.candidate_count != null && phrase('候选 {0} 条', [scope.candidate_count]),
    scope.top_k != null && phrase('取前 {0} 条', [scope.top_k]),
  ].filter(Boolean).join(' · ');
}

function cellMetricValue(entry, ratio) {
  if (!entry) return '—';
  const count = entry.traceSamples ?? entry.count;
  const knownCount = Number.isFinite(count) && count >= 0;
  if (knownCount && count === 0) return '—';
  // A single measured value is more informative than an interpolated histogram percentile.
  const estimated = knownCount && !Number.isInteger(count);
  const single = !ratio && count === 1 && Number.isFinite(entry.value);
  // Scrape extrapolation can turn one event into e.g. 1.05. Keep the estimate distinct from a measured single event.
  const sparseMean = !ratio && estimated && count < 2 && Number.isFinite(entry.value);
  const percentile = !single && !sparseMean && !ratio && ['p95', 'p50', 'p99'].find(key => Number.isFinite(entry[key]));
  const value = percentile ? entry[percentile] : entry.value;
  if (!Number.isFinite(value)) return '—';
  const scope = ragScopeLabel(entry.scope);
  return (
    <span className="ix-table-value" title={scope || undefined}>
      {formatMetricValue(value, undefined, ratio ? '%' : ' ms')}
      {percentile && <small>{percentile.toUpperCase()}</small>}
      {sparseMean && <small>{phrase('窗口均值')}</small>}
      {!ratio && knownCount && <small>
        {entry.traceSamples != null ? phrase('Trace 样本 {0}', [count])
          : estimated ? phrase('估算样本数 {0}', [count < 0.01 ? '<0.01' : Number(count.toFixed(2))])
          : single ? phrase('单次实测') : phrase('样本数 {0}', [count])}
      </small>}
      {entry.metricId === 'RUN-007' && entry.scope?.rerank_model &&
        <small>{entry.scope.rerank_model}</small>}
    </span>
  );
}

const SLICE_KEYS = ['index', 'knowledge_base', 'rerank_model', 'query_type', 'intent'];

function scopeConflicts(existingScopes, candidateScope) {
  if (!candidateScope) return false;
  return SLICE_KEYS.some(key => {
    const next = candidateScope[key];
    if (!next) return false;
    return existingScopes.some(scope => scope?.[key] && scope[key] !== next);
  });
}

function observationRank(row) {
  const at = row?.at ? Date.parse(row.at) : NaN;
  const severity = Number.isFinite(row?.p95) ? row.p95
    : Number.isFinite(row?.value) ? row.value : Number.NEGATIVE_INFINITY;
  return [Number.isFinite(at) ? at : Number.NEGATIVE_INFINITY, severity];
}

function preferObservation(candidate, current) {
  const [candidateAt, candidateSeverity] = observationRank(candidate);
  const [currentAt, currentSeverity] = observationRank(current);
  return candidateAt > currentAt
    || (candidateAt === currentAt && candidateSeverity > currentSeverity);
}

export default function InsightRagPanel({ observations = [], calls = [] }) {
  const [filter, setFilter] = useState('');

  const grouped = useMemo(() => {
    const raw = STAGES.flatMap(([metricId, name]) => {
      const matches = observations.filter(row => row.metricId === metricId);
      const stageName = metricId === 'RUN-006' ? 'rag:retrieve' : metricId === 'RUN-007' ? 'rag:rerank' : null;
      const observedSystems = new Set(matches.map(row => row.system));
      const traceRows = stageName == null ? [] : calls.filter(call => call.kind === 'RAG'
        && call.name?.toLowerCase() === stageName && Number.isFinite(call.latencyP95) && !observedSystems.has(call.system))
        .map(call => ({ metricId, name, system: call.system, p95: call.latencyP95, traceSamples: call.latencySamples,
          scope: { operation: call.name } }));
      return [...matches.map(row => ({ ...row, name })), ...traceRows];
    });
    if (!raw.length) return [];

    // 按系统横向汇总为一行（避免 100 个系统/Agent 展开成几百行竖表）；同系统存在不同索引/知识库/重排模型切片时保留独立行。
    // 同一指标出现多个不冲突的观测切片（如 RUN-008 按 candidate_count/top_k 分片）不再另起半空行，
    // 而是取同切片族里最新的一条（同时间取更高时延），否则会出现只有「检索链路总耗时」有值的重复系统行。
    const rows = [];
    for (const row of raw) {
      const sys = row.system || '—';
      let bucket = rows.find(item => item.system === sys
        && !scopeConflicts(item.rawScopes, row.scope));
      if (!bucket) {
        bucket = {
          rowKey: `${sys}#${rows.length}`,
          system: sys,
          metrics: {},
          latestAt: null,
          historical: false,
          rawScopes: [],
          scopes: new Set(),
          traceSamples: null,
        };
        rows.push(bucket);
      }
      const current = bucket.metrics[row.metricId];
      if (!current || preferObservation(row, current)) bucket.metrics[row.metricId] = row;
      if (row.scope) bucket.rawScopes.push(row.scope);
      if (row.at && (!bucket.latestAt || Date.parse(row.at) > Date.parse(bucket.latestAt))) {
        bucket.latestAt = row.at;
        bucket.historical = Boolean(row.historical);
      }
      if (row.traceSamples != null) bucket.traceSamples = row.traceSamples;
      const label = ragScopeLabel(row.scope);
      if (label) bucket.scopes.add(label);
    }
    return rows.map(item => ({
      ...item,
      scopeSummary: [...item.scopes][0] || '',
    }));
  }, [observations, calls]);

  if (!grouped.length) return null;

  const query = filter.trim().toLowerCase();
  const visible = query
    ? grouped.filter(row => row.system.toLowerCase().includes(query) || row.scopeSummary.toLowerCase().includes(query))
    : grouped;

  const columns = [
    {
      title: '系统',
      dataIndex: 'system',
      render: (value, row) => (
        <>
          <span className="ix-table-metric">{value}</span>
          {row.scopeSummary && <small className="ix-source-name">{row.scopeSummary}</small>}
        </>
      ),
    },
    { title: '向量检索', align: 'right', key: 'RUN-006', render: (_, row) => cellMetricValue(row.metrics['RUN-006'], false) },
    { title: '结果重排', align: 'right', key: 'RUN-007', render: (_, row) => cellMetricValue(row.metrics['RUN-007'], false) },
    { title: '检索链路总耗时', align: 'right', key: 'RUN-008', render: (_, row) => cellMetricValue(row.metrics['RUN-008'], false) },
    { title: '检索空结果占比', align: 'right', key: 'QLT-011', render: (_, row) => cellMetricValue(row.metrics['QLT-011'], true) },
    {
      title: '最近观测',
      key: 'at',
      render: (_, row) => row.latestAt
        ? formatBeijingTime(row.latestAt) + (row.historical ? ' · ' + phrase('历史参考') : '')
        : row.traceSamples != null
          ? phrase('所选时段 · {0} 次调用实测', [row.traceSamples])
          : '—',
    },
  ];

  return (
    <Panel
      title="RAG 链路与检索质量"
      extra={grouped.length > 5 && (
        <input
          type="search"
          className="ix-select"
          value={filter}
          onChange={e => setFilter(e.target.value)}
          placeholder={phrase('筛选系统')}
          aria-label={phrase('筛选系统')}
          style={{ width: 160 }}
        />
      )}
    >
      <Table
        className="ix-table"
        data-testid="external-rag-observations"
        columns={localizeColumns(columns)}
        dataSource={visible}
        rowKey="rowKey"
        pagination={visible.length > 10 ? { pageSize: 10, showSizeChanger: false } : false}
        scroll={{ x: 680 }}
      />
    </Panel>
  );
}
