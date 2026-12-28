import React from 'react';
import Table from 'antd/es/table';
import { phrase, localizeColumns } from '../i18n/phrases';
import { formatMetricValue } from '../services/insightAdapters';
import { Panel } from './insightPresentation';

const showMs = (value) => formatMetricValue(value, undefined, " ms");
const firstFinite = (...values) => values.find(Number.isFinite);

export default function InsightLatencyPanels({ dimension, performance, model, range }) {
  const timingRows = performance.pairedTimingRows === undefined ? performance.rows : performance.pairedTimingRows;
  const rows = (Array.isArray(timingRows) ? timingRows : []).filter(row => {
    if (!row) return false;
    if (dimension !== 'llm' || !model) return true;
    return typeof row.model === 'string' && row.model.slice(row.model.indexOf('/') + 1) === model;
  });
  const paired = rows.filter(row => row.pairedSamples > 0);
  const ttft = rows.filter(row => row.streamTtftSamples > 0 || row.pairedSamples > 0).map(row => ({
    key: dimension === 'agent' ? row.agent : row.model,
    p50: firstFinite(row.streamTtftP50, row.pairedTtftP50, row.ttftP50),
    p95: firstFinite(row.streamTtftP95, row.pairedTtftP95, row.ttftP95),
    p99: firstFinite(row.streamTtftP99, row.pairedTtftP99, row.ttftP99),
  })).filter(row => row.key && [row.p50, row.p95, row.p99].some(Number.isFinite));
  const scale = Math.max(1, ...ttft.flatMap(row => [row.p50 || 0, row.p95 || 0, row.p99 || 0]));
  const pairedColumns = [
    { title: dimension === 'agent' ? 'Agent' : '模型', dataIndex: dimension === 'agent' ? 'agent' : 'model' },
    { title: 'TTFT P50', dataIndex: 'pairedTtftP50', align: 'right', render: showMs },
    { title: 'TPOT P50', dataIndex: 'tpotP50', align: 'right', render: value => formatMetricValue(value, undefined, ' ms/token') },
    { title: '流式样本', dataIndex: 'pairedSamples', align: 'right' },
  ];
  const periodTag = range ? `${phrase('所选时段')} · ${range}` : phrase('所选时段');
  return (
    <div className="ix-comparison" data-testid="perf-latency-panels">
      <Panel title="TTFT 延迟分布" extra={<span className="ix-period-tag">{periodTag}</span>}>
        {ttft.length ? <div className="ix-latency-bars">
          {ttft.map(row => <div key={row.key} className="ix-latency-group">
            <div className="ix-latency-source">{row.key}</div>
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
