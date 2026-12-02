import React from 'react';
import Table from 'antd/es/table';
import { phrase, localizeColumns } from '../i18n/phrases';
import { formatMetricValue } from '../services/insightAdapters';

const digits = (unit) => (value) => <span className="ix-table-value">{formatMetricValue(value, unit === '%' ? '%' : undefined, unit)}</span>;

const tokenUsage = (field) => (value, row) => (
  <span className="ix-table-value">
    {formatMetricValue(value)}
    {row[field] > 0 && row[field] < row.calls && <small>{phrase('{0}/{1} 次有用量', [row[field], row.calls])}</small>}
  </span>
);

export default function InsightPerformanceTable({ response, dimension, tokenOnly = false }) {
  const group = dimension === 'agent' ? 'agent' : 'model';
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
      { title: '平均耗时', dataIndex: 'totalLatency', align: 'right', render: digits(' ms') },
      { title: 'P95 耗时', dataIndex: 'latencyP95', align: 'right', render: value => (
        <span className="ix-table-value ix-perf-p95">{formatMetricValue(value, undefined, ' ms')}</span>
      ) },
      { title: '错误率', dataIndex: 'errorRate', align: 'right', render: value => (
        <span className="ix-table-value" data-error={value > 0 ? 'some' : value === 0 ? 'none' : undefined}>
          {formatMetricValue(value, '%', '%')}
        </span>
      ) },
    ] : []),
    { title: '输入 Token', dataIndex: 'inputTokens', align: 'right', render: tokenUsage('inputTokenSamples') },
    { title: '输出 Token', dataIndex: 'outputTokens', align: 'right', render: tokenUsage('outputTokenSamples') },
  ];
  const rows = response.rows.filter(row => !tokenOnly || row.inputTokens != null || row.outputTokens != null)
    .sort((a, b) => tokenOnly
      ? ((b.inputTokens ?? 0) + (b.outputTokens ?? 0)) - ((a.inputTokens ?? 0) + (a.outputTokens ?? 0))
      : (b.calls ?? 0) - (a.calls ?? 0));
  return <Table
    className="ix-table"
    columns={localizeColumns(columns)}
    dataSource={rows}
    loading={response.loading}
    pagination={rows.length > 12 ? { pageSize: 12, hideOnSinglePage: true } : false}
    rowKey={group}
    scroll={{ x: tokenOnly ? 430 : 705 }}
    locale={{ emptyText: phrase(response.error ? '维度数据加载失败' : '所选时段暂无数据') }}
  />;
}
