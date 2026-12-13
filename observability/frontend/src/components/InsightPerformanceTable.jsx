import React from 'react';
import Table from 'antd/es/table';
import { phrase, localizeColumns } from '../i18n/phrases';
import { formatMetricValue } from '../services/insightAdapters';

const digits = (unit) => (value) => <span className="ix-table-value">{formatMetricValue(value, unit === '%' ? '%' : undefined, unit)}</span>;

export function InsightPerformanceSummary({ kpis }) {
  if (!kpis || !Number.isFinite(kpis.totalCalls)) return null;
  const items = [
    ['模型调用', kpis.totalCalls], ['平均耗时', kpis.avgLatency, ' ms'],
    ['错误率', kpis.errorRate, '%', '调用结果记录不足'],
    ['总 Token 用量', kpis.totalTokens, undefined, 'Token 样本覆盖不足'],
  ];
  return <dl className="ix-perf-summary" data-testid="insight-perf-dimension-summary">
    {items.map(([label, value, unit, missing]) => <div key={label}>
      <dt>{phrase(label)}</dt><dd>{formatMetricValue(value, unit, unit)}</dd>
      {value == null && missing && <span className="ix-source-name">{phrase(missing)}</span>}
    </div>)}
  </dl>;
}

const tokenUsage = (field) => (value, row) => (
  <span className="ix-table-value">
    {formatMetricValue(value)}
    {row[field] > 0 && row[field] < row.calls && <small>{phrase('{0}/{1} 次有用量', [row[field], row.calls])}</small>}
  </span>
);

/**
 * @param tokenOnly 只有 Token 用量列（Token 页的折叠明细用）。
 * @param hideTokens 只有时延/TTFT/错误率列（Agent 性能页的 LLM 维度用）——
 *   Token 用量与趋势已归 Token 页，同一批模型表不在两页重复堆砌。
 */
export default function InsightPerformanceTable({ response, dimension, tokenOnly = false, hideTokens = false }) {
  const group = dimension === 'agent' ? 'agent' : 'model';
  const observedLatencies = [...new Set(response.rows.map(row => row.latencyP95).filter(Number.isFinite))]
    .sort((a, b) => a - b);
  const latencyBand = value => {
    if (observedLatencies.length < 3 || !Number.isFinite(value)) return undefined;
    const rank = observedLatencies.indexOf(value) / (observedLatencies.length - 1);
    return rank < 1 / 3 ? 'low' : rank > 2 / 3 ? 'high' : 'middle';
  };
  const columns = [
    { title: dimension === 'agent' ? 'Agent' : '模型', dataIndex: group,
      render: (key) => {
        const separator = key.indexOf('/');
        const name = separator >= 0 ? key.slice(separator + 1) : key;
        return <span className="ix-table-metric">{name}
          {separator >= 0 && <small className="ix-source-name">{key.slice(0, separator)}</small>}
        </span>;
      },
    },
    ...(!tokenOnly ? [
      { title: '模型调用', dataIndex: 'calls', align: 'right', render: digits() },
      { title: '平均耗时', dataIndex: 'totalLatency', align: 'right', render: (value, row) => {
        const { calls, latencySampleCount } = row;
        const partial = Number.isFinite(value) && Number.isInteger(calls)
          && Number.isInteger(latencySampleCount) && latencySampleCount > 0 && latencySampleCount < calls;
        return <span className="ix-table-value">
          {formatMetricValue(value, undefined, ' ms')}
          {partial && <small>{phrase('已计时 {0}/{1} 次', [formatMetricValue(latencySampleCount), formatMetricValue(calls)])}</small>}
        </span>;
      } },
      { title: 'P95 耗时', dataIndex: 'latencyP95', align: 'right', render: (value, row) => (
        <div className="ix-p95-value">
          <span className="ix-table-value ix-perf-p95" data-latency={latencyBand(value)}>{formatMetricValue(value, undefined, ' ms')}</span>
          {Number.isFinite(value) && Number.isInteger(row.latencySampleCount) && <small className="ix-source-name">
            {phrase('{0} 个时延样本', [formatMetricValue(row.latencySampleCount)])}
          </small>}
        </div>
      ) },
      { title: '错误率', dataIndex: 'errorRate', align: 'right', render: value => (
        <span className="ix-table-value" data-error={value > 0 ? 'some' : value === 0 ? 'none' : undefined}>
          {formatMetricValue(value, '%', '%')}
        </span>
      ) },
    ] : []),
    ...(hideTokens ? [] : [
      { title: '输入 Token', dataIndex: 'inputTokens', align: 'right', render: tokenUsage('inputTokenSamples') },
      { title: '输出 Token', dataIndex: 'outputTokens', align: 'right', render: tokenUsage('outputTokenSamples') },
    ]),
  ];
  const rows = response.rows.filter(row => !tokenOnly || row.inputTokens != null || row.outputTokens != null)
    .sort((a, b) => tokenOnly
      ? ((b.inputTokens ?? 0) + (b.outputTokens ?? 0)) - ((a.inputTokens ?? 0) + (a.outputTokens ?? 0))
      : (b.calls ?? 0) - (a.calls ?? 0));
  return <>{!tokenOnly && observedLatencies.length >= 3 && <div className="ix-latency-legend">
    {phrase('P95 表内比较')}
    {[['low', '较低'], ['middle', '居中'], ['high', '较高']].map(([band, label]) =>
      <span key={band} data-latency={band}>{phrase(label)}</span>)}
  </div>}<Table
    className="ix-table"
    columns={localizeColumns(columns)}
    dataSource={rows}
    loading={response.loading}
    pagination={rows.length > 12 ? { pageSize: 12, hideOnSinglePage: true } : false}
    rowKey={group}
    scroll={{ x: tokenOnly ? 430 : hideTokens ? 560 : 705 }}
    locale={{ emptyText: phrase(response.error ? '维度数据加载失败' : '所选时段暂无数据') }}
  /></>;
}
