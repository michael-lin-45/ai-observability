import React from 'react';
import Table from 'antd/es/table';
import { phrase, localizeColumns } from '../i18n/phrases';
import { formatMetricValue } from '../services/insightAdapters';
import { formatBeijingTime } from '../utils/time';
import { Panel } from './insightPresentation';

const showMs = (value) => formatMetricValue(value, undefined, " ms");

function latencyIdentity(row, dimension) {
  const scope = row.scope || {};
  const agent = scope.agent_id || scope.agent || scope['agent.name'] || scope['gen_ai.agent.name'];
  const model = scope.model || scope['gen_ai.request.model'] || scope['gen_ai.response.model'];
  const labels = dimension === 'agent' ? [agent, model] : [model, agent];
  const streaming = String(scope.streaming);
  const streamLabel = streaming === 'true' ? '流式' : streaming === 'false' ? '非流式' : null;
  return { label: labels[0], source: [...labels, row.system].filter(Boolean).join(' · '), streamLabel };
}

export default function InsightLatencyPanels({ observations, dimension, performance, model }) {
  const ttft = (observations?.latency || [])
    .filter(row => row.metricId === 'RUN-004' && [row.p50, row.p95, row.p99].some(Number.isFinite))
    .map(row => ({ ...row, ...latencyIdentity(row, dimension) }));
  const dimensionSystems = new Set(ttft.filter(row => row.label).map(row => row.system));
  const percentiles = ttft.filter(row => model
    ? row.label === model
    : row.label || !dimensionSystems.has(row.system));
  const timingRows = performance.pairedTimingRows === undefined ? performance.rows : performance.pairedTimingRows;
  const paired = (Array.isArray(timingRows) ? timingRows : []).filter(row => {
    if (!(row?.pairedSamples > 0)) return false;
    if (dimension !== 'llm' || !model) return true;
    return typeof row.model === 'string' && row.model.slice(row.model.indexOf('/') + 1) === model;
  });
  const scale = Math.max(1, ...percentiles.flatMap(row => [row.p50 || 0, row.p95 || 0, row.p99 || 0]));
  const pairedColumns = [
    { title: dimension === 'agent' ? 'Agent' : '模型', dataIndex: dimension === 'agent' ? 'agent' : 'model' },
    { title: 'TTFT P50', dataIndex: 'pairedTtftP50', align: 'right', render: showMs },
    { title: 'TPOT P50', dataIndex: 'tpotP50', align: 'right', render: value => formatMetricValue(value, undefined, ' ms/token') },
    { title: '流式样本', dataIndex: 'pairedSamples', align: 'right' },
  ];
  const rowKey = (row) => JSON.stringify([row.metricId, row.system, row.scope]);
  return (
    <div className="ix-comparison" data-testid="perf-latency-panels">
      <Panel title="TTFT 延迟分布" extra={<span className="ix-period-tag">{phrase('最近指标观测')}</span>}>
        {percentiles.length ? <div className="ix-latency-bars">
          {percentiles.map(row => <div key={rowKey(row)} className="ix-latency-group">
            <div className="ix-latency-source">{row.source}
              <small>{row.streamLabel && `${phrase(row.streamLabel)} · `}
                {!row.label && `${phrase('未按当前维度分组')} · `}
                {formatBeijingTime(row.at)}{row.historical ? ' · ' + phrase('历史参考') : ''}</small>
            </div>
            {['p50', 'p95', 'p99'].filter(stat => Number.isFinite(row[stat])).map(stat => (
              <div className="ix-latency-bar" key={stat} data-percentile={stat}>
                <span>{stat.toUpperCase()}</span>
                <meter min={0} max={scale} value={row[stat]} aria-label={stat.toUpperCase()} />
                <span>{showMs(row[stat])}</span>
              </div>
            ))}
          </div>)}
        </div> : <div className="ix-muted-empty">{phrase('所选时段暂无 TTFT 数据')}</div>}
      </Panel>
      <Panel title="TTFT 与 TPOT" extra={<span className="ix-period-tag">{phrase('所选时段 · 流式调用')}</span>}>
        <Table className="ix-table" columns={localizeColumns(pairedColumns)} dataSource={paired}
          rowKey={dimension === 'agent' ? 'agent' : 'model'}
          size="small" pagination={paired.length > 10 ? { pageSize: 10 } : false} scroll={{ x: 440 }}
          loading={performance.loading}
          locale={{ emptyText: phrase(performance.error ? '维度数据加载失败' : '所选时段暂无可配对的流式样本') }} />
        {paired.length > 0 && <p className="ix-chart-note">{phrase('按同次流式调用的首文本、完成时间及实际输出 Token 统计')}</p>}
      </Panel>
    </div>
  );
}
