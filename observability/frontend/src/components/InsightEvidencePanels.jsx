import React from 'react';
import Table from 'antd/es/table';
import EChart from './charts/EChart';
import { Panel } from './insightPresentation';
import { toIntentLabel } from '../services/confusionStats';
import { formatMetricValue } from '../services/insightAdapters';
import { formatBeijingTime } from '../utils/time';
import { localizeColumns, phrase } from '../i18n/phrases';
import { openSessionReplay } from '../utils/nav';

const numberColumn = (title, dataIndex, displayUnit) => ({
  title, dataIndex, align: 'right',
  render: value => <span className="ix-table-value">{formatMetricValue(value, undefined, displayUnit)}</span>,
});

function EvidenceTable({ rows, rowKey, columns, width = 460 }) {
  return <Table className="ix-table" dataSource={rows} rowKey={rowKey}
    columns={localizeColumns(columns)} scroll={{ x: width }}
    pagination={rows.length > 10 ? { pageSize: 10, hideOnSinglePage: true } : false} />;
}

const displayIntent = code => phrase(toIntentLabel(code));
const displayPage = page => phrase(({ chat: '聊天', wealth: '理财', transfer: '转账', bills: '账单' })[page] || page);

function NamedCounts({ items, unit, displayName = name => name }) {
  const maximum = Math.max(...items.map(item => item.value));
  return <div className="ix-stage-list">{items.map(item => <div className="ix-evidence-count" key={item.name}>
    <span title={displayName(item.name)}>{displayName(item.name)}</span>
    <meter min={0} max={maximum || 1} value={item.value} aria-label={displayName(item.name)} />
    <strong>{formatMetricValue(item.value, undefined, unit)}</strong>
  </div>)}</div>;
}

export function InsightTrafficEvidence({ rows }) {
  if (!rows?.length) return null;
  const total = rows.reduce((sum, row) => sum + row.visits, 0);
  const pages = new Map();
  for (const row of rows) pages.set(row.page, (pages.get(row.page) || 0) + row.visits);
  const ranked = [...pages].map(([name, value]) => ({ name, value })).sort((a, b) => b.value - a.value);
  return <div className="ix-report-grid" data-testid="insight-traffic">
    <Panel title="页面访问分布" extra={<span className="ix-evidence-total">{phrase('共 {0} 次访问', [formatMetricValue(total)])}</span>}>
      <NamedCounts items={ranked.slice(0, 10)} unit="次" displayName={displayPage} />
    </Panel>
    <Panel title="页面访问明细">
      <EvidenceTable rows={rows} rowKey={row => JSON.stringify([row.system, row.page])} columns={[
        { title: '页面', dataIndex: 'page', render: displayPage }, { title: '系统', dataIndex: 'system' },
        numberColumn('访问次数', 'visits'), numberColumn('可识别访客', 'knownVisitors'),
      ]} />
    </Panel>
  </div>;
}

export function InsightIntentEvidence({ rows }) {
  if (!rows?.length) return null;
  const intents = new Map();
  for (const row of rows) intents.set(row.intent, (intents.get(row.intent) || 0) + row.turns);
  const ranked = [...intents].map(([name, value]) => ({ name, value })).sort((a, b) => b.value - a.value);
  const columns = [{ title: '意图', dataIndex: 'intent', render: displayIntent }, { title: '系统', dataIndex: 'system' }, numberColumn('记录轮次', 'turns')];
  if (rows.some(row => row.confidenceSamples > 0)) {
    columns.push({ ...numberColumn('平均置信度', 'averageConfidence', '%'), render: (value, row) => (
      <span className="ix-table-value">{formatMetricValue(value, undefined, '%')}
        {row.confidenceSamples > 0 && <small>{phrase('{0} 条样本', [row.confidenceSamples])}</small>}
      </span>
    ) });
  }
  return <div className="ix-report-grid" data-testid="insight-intent-evidence">
    <Panel title="路由意图分布"><NamedCounts items={ranked.slice(0, 10)} unit="轮" displayName={displayIntent} /></Panel>
    <Panel title="路由意图明细">
      <EvidenceTable rows={rows} rowKey={row => JSON.stringify([row.system, row.intent])} columns={columns} />
    </Panel>
  </div>;
}

export function InsightSlowSessions({ measurement, canReplay }) {
  if (!measurement?.samples) return null;
  const rows = measurement.rows || [];
  return <Panel title="会话耗时" testId="insight-slow-sessions" extra={
    <span className="ix-evidence-total">{phrase('{0} 个会话', [measurement.samples])}</span>
  }>
    <div className="ix-latency-lead"><span>P90</span><strong>{formatMetricValue(measurement.p90Ms, undefined, ' ms')}</strong></div>
    {rows.length > 0 && <EvidenceTable rows={rows} width={495} rowKey={row => JSON.stringify([row.system, row.producer, row.sessionId])}
      columns={[{ title: '开始时间', dataIndex: 'startedAt', render: formatBeijingTime },
        { title: '系统', dataIndex: 'system' }, numberColumn('耗时', 'durationMs', ' ms'), numberColumn('轮次', 'turns'),
        ...(canReplay ? [{ title:'会话', key:'replay', render: (_, row) => row.producer && row.sessionId
          ? <button type="button" className="ix-link-button" onClick={() => openSessionReplay(row.sessionId, { systemKey:row.system, producer:row.producer })}>
            {phrase('查看会话')}</button> : null }] : []),
      ]} />}
  </Panel>;
}

export function InsightTokenDistribution({ rows }) {
  const fields = ['inputTokens', 'outputTokens'];
  const empty = () => ({ value: 0, inputTokens: null, outputTokens: null });
  const add = (entry, row) => {
    for (const field of fields) {
      const value = row[field];
      if (Number.isFinite(value) && value >= 0) {
        entry[field] = (entry[field] ?? 0) + value;
        entry.value += value;
      }
    }
    return entry;
  };
  const byIntent = new Map();
  for (const row of rows || []) {
    byIntent.set(row.intent, add(byIntent.get(row.intent) || empty(), row));
  }
  const ranked = [...byIntent].map(([name, values]) => ({ name: displayIntent(name), ...values }))
    .filter(entry => fields.some(field => entry[field] !== null))
    .sort((a, b) => b.value - a.value);
  if (!ranked.length) return null;
  const items = ranked.slice(0, 5);
  if (ranked.length > 5) items.push({ name: phrase('其他意图'), ...ranked.slice(5).reduce(add, empty()) });
  const total = ranked.reduce((sum, item) => sum + item.value, 0);
  const option = {
    animationDuration: 380, color: ['#2f659f', '#31a292'],
    legend: { top: 5, right: 10, icon: 'roundRect' },
    tooltip: { trigger: 'axis', renderMode: 'richText', axisPointer: { type: 'shadow' },
      valueFormatter: value => formatMetricValue(value) },
    grid: { left: 108, right: 22, top: 48, bottom: 30 },
    xAxis: { type: 'value', splitLine: { lineStyle: { color: '#e5edf4', type: 'dashed' } } },
    yAxis: { type: 'category', inverse: true, data: items.map(item => item.name),
      axisLabel: { width: 88, overflow: 'truncate' }, axisTick: { show: false } },
    series: fields.map((field, index) => ({ type: 'bar', stack: 'token', barMaxWidth: 22,
      name: phrase(index === 0 ? '输入 Token' : '输出 Token'), data: items.map(item => item[field]) })),
  };
  return <Panel title="已归属 Token 分布" testId="insight-token-distribution"
    extra={<strong className="ix-evidence-total">{formatMetricValue(total)}</strong>}>
    <div className="ix-chart-surface" role="img" aria-label={phrase('已归属 Token 分布')}>
      <EChart option={option} style={{ height: Math.max(194, items.length * 36 + 78) }} notMerge />
    </div>
  </Panel>;
}
