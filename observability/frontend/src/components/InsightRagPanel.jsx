import React from 'react';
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

export default function InsightRagPanel({ observations = [], calls = [] }) {
  const rows = STAGES.flatMap(([metricId, name]) => {
    const matches = observations.filter(row => row.metricId === metricId);
    const stageName = metricId === 'RUN-006' ? 'rag:retrieve' : metricId === 'RUN-007' ? 'rag:rerank' : null;
    const observedSystems = new Set(matches.map(row => row.system));
    const traceRows = stageName == null ? [] : calls.filter(call => call.kind === 'RAG'
      && call.name?.toLowerCase() === stageName && Number.isFinite(call.latencyP95) && !observedSystems.has(call.system))
      .map(call => ({ metricId, name, system: call.system, p95: call.latencyP95, traceSamples: call.latencySamples,
        scope: { operation: call.name } }));
    return [...matches.map(row => ({ ...row, name })), ...traceRows];
  });
  if (!rows.length) return null;
  const columns = [
    { title: '指标', key: 'name', render: (_, row) => <span className="ix-table-metric">{phrase(row.name)}</span> },
    { title: '系统', dataIndex: 'system', render: (value, row) => {
      const scopeLabel = ragScopeLabel(row.scope);
      return <>{value || '—'}{scopeLabel && <small className="ix-source-name">{scopeLabel}</small>}</>;
    } },
    { title: '观测值', align: 'right', key: 'value', render: (_, row) => {
      const ratio = row.metricId === 'QLT-011';
      const percentile = !ratio && ['p95', 'p50', 'p99'].find(key => Number.isFinite(row[key]));
      const value = percentile ? row[percentile] : row.value;
      return <span className="ix-table-value">
        {formatMetricValue(value, undefined, ratio ? '%' : ' ms')}
        {percentile && <small>{percentile.toUpperCase()}</small>}
      </span>;
    } },
    { title: '观测时间或来源', key: 'at', render: (_, row) => row.at
      ? formatBeijingTime(row.at) + (row.historical ? ' · ' + phrase('历史参考') : '')
      : phrase('所选时段 · {0} 次调用实测', [row.traceSamples]) },
  ];
  return <Panel title="RAG 链路与检索质量">
    <Table className="ix-table" data-testid="external-rag-observations" columns={localizeColumns(columns)}
      dataSource={rows} rowKey={row => JSON.stringify([row.metricId, row.system, row.scope])}
      pagination={rows.length > 12 ? { pageSize: 12 } : false} scroll={{ x: 530 }} />
  </Panel>;
}
