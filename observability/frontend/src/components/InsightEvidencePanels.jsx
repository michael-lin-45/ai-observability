import React, { useEffect, useState } from 'react';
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

function EvidenceTable({ rows, rowKey, columns, width = 460, className = 'ix-table' }) {
  return <Table className={className} dataSource={rows} rowKey={rowKey}
    columns={localizeColumns(columns)} scroll={width == null ? undefined : { x: width }}
    pagination={rows.length > 10 ? { pageSize: 10, hideOnSinglePage: true } : false} />;
}

const displayIntent = code => phrase(toIntentLabel(code));
const displayPage = page => phrase(({ chat: '聊天', wealth: '理财', transfer: '转账', bills: '账单' })[page] || page);

export function readableIntentLabels(intents, hasOtherBucket, labelFor = intent => displayIntent(intent || 'UNKNOWN')) {
  const labels = new Map([...new Set(intents)].map(intent => [intent, labelFor(intent)]));
  const counts = new Map(hasOtherBucket ? [[phrase('其他意图'), 1]] : []);
  for (const label of labels.values()) counts.set(label, (counts.get(label) || 0) + 1);
  return new Map([...labels].map(([intent, label]) => [intent, counts.get(label) > 1
    ? `${label} · ${intent || phrase('未记录')}` : label]));
}

function NamedCounts({ items, unit, displayName = name => name }) {
  const total = items.reduce((sum, item) => sum + item.value, 0);
  return <div className="ix-stage-list">{items.map(item => <div className="ix-evidence-count" key={item.name}>
    <span title={displayName(item.name)}>{displayName(item.name)}</span>
    <meter max={total || 1} value={item.value} aria-hidden="true" />
    <strong>{formatMetricValue(item.value, undefined, unit)}</strong>
    <small>{formatMetricValue(total ? item.value / total : null, undefined, '%')}</small>
  </div>)}</div>;
}

export function InsightComposition({ title, parts, testId, showCounts = true }) {
  if (!parts.every(({ value }) => Number.isFinite(value) && value >= 0)) return null;
  const total = parts.reduce((sum, { value }) => sum + value, 0);
  if (!(total > 0)) return null;
  return <section className="ix-composition" data-testid={testId} aria-label={phrase(title)}>
    <h3>{phrase(title)}</h3>
    <div className="ix-composition__track" aria-hidden="true">
      {parts.filter(({ value }) => value > 0).map(({ label, value, color }) =>
        <span key={label} style={{ flexGrow: value, backgroundColor: color }} />)}
    </div>
    <ul className="ix-composition__legend">
      {parts.map(({ label, value, color }) => <li key={label}>
        <i aria-hidden="true" style={{ backgroundColor: color }} /><span>{phrase(label)}</span>
        {showCounts && <strong>{formatMetricValue(value)}</strong>}
        <span>{formatMetricValue(value / total, undefined, '%')}</span>
      </li>)}
    </ul>
  </section>;
}

export function InsightTrafficEvidence({ rows }) {
  if (!rows?.length) return null;
  const total = rows.reduce((sum, row) => sum + row.visits, 0);
  const pages = new Map();
  for (const row of rows) pages.set(row.page, (pages.get(row.page) || 0) + row.visits);
  const ranked = [...pages].map(([name, value]) => ({ name, value })).sort((a, b) => b.value - a.value);
  const displayed = ranked.slice(0, DISTRIBUTION_LIMIT);
  if (ranked.length > DISTRIBUTION_LIMIT) displayed.push({ name: '其他页面', value: ranked.slice(DISTRIBUTION_LIMIT).reduce((sum, row) => sum + row.value, 0) });
  return <Panel title="页面访问分布" testId="insight-traffic"
    extra={<span className="ix-evidence-total">{phrase('共 {0} 次访问', [formatMetricValue(total)])}</span>}>
    <NamedCounts items={displayed} unit="次" displayName={displayPage} />
    <details className="ix-business-details">
      <summary>{phrase('页面访问明细')}</summary>
      <EvidenceTable rows={rows} rowKey={row => JSON.stringify([row.system, row.page])} columns={[
        { title: '页面', dataIndex: 'page', render: displayPage }, { title: '系统', dataIndex: 'system' },
        numberColumn('访问次数', 'visits'), numberColumn('可识别访客', 'knownVisitors'),
      ]} />
    </details>
  </Panel>;
}

const DISTRIBUTION_LIMIT = 8;
const routeAgentKey = row => JSON.stringify([row.system, row.agent]);

export function InsightIntentEvidence({ rows, agentRows, routeAgent, onRouteAgentChange }) {
  const [localAgent, setLocalAgent] = useState('');
  const agentFilter = routeAgent ?? localAgent;
  const routesAvailable = Array.isArray(rows);
  if (!routesAvailable || rows.length === 0) {
    return <Panel title="路由意图分布" testId="insight-intent-evidence" dense>
      <p className="ix-inline-status">{phrase(routesAvailable
        ? '所选时段无路由意图记录'
        : '暂未取得路由意图数据')}</p>
    </Panel>;
  }
  const agents = new Map();
  let attributedTurns = 0;
  let unassignedTurns = 0;
  for (const row of agentRows || []) {
    if (row.agent) {
      agents.set(routeAgentKey(row), `${row.agent} · ${row.system}`);
      attributedTurns += row.turns;
    } else {
      unassignedTurns += row.turns;
    }
  }
  if (agents.size && unassignedTurns) agents.set('unassigned', phrase('未归属智能体'));
  const selected = agents.has(agentFilter) ? agentFilter : '';
  const scopedRows = selected ? agentRows.filter(row => selected === 'unassigned' ? !row.agent : routeAgentKey(row) === selected) : rows;
  const sorted = [...scopedRows].sort((a, b) => b.turns - a.turns);
  const allIntents = new Set(rows.map(row => row.intent));
  const labels = readableIntentLabels(allIntents, allIntents.size > DISTRIBUTION_LIMIT);
  const labelFor = intent => labels.get(intent) || displayIntent(intent || 'UNKNOWN');
  const counts = new Map();
  for (const row of sorted) counts.set(row.intent, (counts.get(row.intent) || 0) + row.turns);
  const ranking = [...counts].map(([key, value]) => ({ key, value, label: labelFor(key) }))
    .sort((a, b) => b.value - a.value || a.label.localeCompare(b.label));
  const total = ranking.reduce((sum, intent) => sum + intent.value, 0);
  const shown = ranking.slice(0, DISTRIBUTION_LIMIT);
  if (ranking.length > DISTRIBUTION_LIMIT) {
    shown.push({ label: phrase('其他意图'), value: ranking.slice(DISTRIBUTION_LIMIT).reduce((sum, intent) => sum + intent.value, 0) });
  }
  const columns = [
    { title: '意图', dataIndex: 'intent', render: (intent, row) => <>
      <strong className="ix-table-metric">{labelFor(intent)}</strong>
      <small className="ix-source-name ix-intent-system-name">{row.system}</small>
    </> },
    { title: '系统', dataIndex: 'system', className: 'ix-intent-system-column' },
    { ...numberColumn('记录轮次', 'turns'), className: 'ix-intent-count-column', render: (value, row) => <div className="ix-intent-volume">
      <meter max={sorted[0].turns || 1} value={value} aria-label={labelFor(row.intent)} />
      <strong>{formatMetricValue(value)}</strong>
    </div> },
  ];
  if (scopedRows.some(row => row.confidenceSamples > 0)) {
    columns.push({ ...numberColumn('平均置信度', 'averageConfidence', '%'), className: 'ix-intent-confidence-column', render: (value, row) => (
      <span className="ix-table-value">{formatMetricValue(value, undefined, '%')}
        {row.confidenceSamples > 0 && <small>{phrase('{0} 条样本', [row.confidenceSamples])}</small>}
      </span>
    ) });
  }
  return <Panel title="路由意图分布" testId="insight-intent-evidence">
    <div className="ix-route-overview">
      <span>{phrase('共 {0} 类意图 · {1} 轮', [formatMetricValue(ranking.length), formatMetricValue(total)])}</span>
      {agents.size > 0 && <select className="ix-select" aria-label={phrase('执行智能体')} value={selected}
        onChange={event => (onRouteAgentChange ?? setLocalAgent)(event.target.value)}>
        <option value="">{phrase('全部智能体')}</option>
        {[...agents].sort((a, b) => a[1].localeCompare(b[1])).map(([key, label]) => <option key={key} value={key}>{label}</option>)}
      </select>}
    </div>
    {selected && <p className="ix-route-selected-agent">{agents.get(selected)}</p>}
    {!selected && unassignedTurns > 0 && attributedTurns > 0 && <p className="ix-chart-note">
      {phrase('已归属智能体 {0} / {1} 轮', [formatMetricValue(attributedTurns), formatMetricValue(total)])}
    </p>}
    {!agents.size && <p className="ix-chart-note">{phrase('暂无智能体归属数据')}</p>}
    <ul className="ix-route-bars" aria-label={phrase('路由意图分布')}>
      {shown.map((intent) => <li key={intent.key == null ? 'other:' : `intent:${intent.key}`}>
        <span>{intent.label}</span>
        <meter aria-hidden="true" max={Math.max(1, total)} value={intent.value} />
        <strong>{formatMetricValue(intent.value)}</strong>
        <span>{formatMetricValue(total > 0 ? intent.value / total : null, undefined, '%')}</span>
      </li>)}
    </ul>
    <details className="ix-route-details">
      <summary>{phrase('路由意图明细')}</summary>
      <EvidenceTable rows={sorted} rowKey={row => JSON.stringify([row.system, row.intent])} columns={columns}
        className="ix-table ix-intent-table" width={null} />
    </details>
  </Panel>;
}

export function InsightSlowSessions({ measurement, canReplay }) {
  if (!measurement?.samples) return null;
  const rows = measurement.rows || [];
  const keyOf = row => JSON.stringify([row.system, row.producer, row.sessionId]);
  const replay = row => canReplay && row.producer && row.sessionId
    ? <button type="button" className="ix-link-button" onClick={() => openSessionReplay(row.sessionId, { systemKey: row.system, producer: row.producer })}>
      {phrase('查看会话')}</button> : null;
  const table = <EvidenceTable rows={rows} width={425} rowKey={keyOf}
    columns={[{ title: '开始时间', dataIndex: 'startedAt', render: formatBeijingTime, width: 110 },
      { title: '系统', dataIndex: 'system' }, numberColumn('耗时', 'durationMs', ' ms'), numberColumn('轮次', 'turns'),
      ...(canReplay ? [{ title: '会话', key: 'replay', width: 83, render: (_, row) => replay(row) }] : []),
    ]} />;
  return <Panel title="会话耗时" testId="insight-slow-sessions" extra={
    <span className="ix-evidence-total">{phrase('P90 样本 {0} 个会话', [formatMetricValue(measurement.samples)])}</span>
  }>
    <div className="ix-latency-lead"><span>P90</span><strong>{formatMetricValue(measurement.p90Ms, undefined, ' ms')}</strong></div>
    {rows.length > 3 ? <>
      <ol className="ix-slow-preview">
        {rows.slice(0, 3).map(row => <li key={keyOf(row)}>
          <div>{formatBeijingTime(row.startedAt)}<small className="ix-source-name">{row.system}</small></div>
          <div><strong>{formatMetricValue(row.durationMs, undefined, ' ms')}</strong>{replay(row)}</div>
        </li>)}
      </ol>
      <details className="ix-business-details">
        <summary>{phrase('查看 {0} 条慢会话', [formatMetricValue(rows.length)])}</summary>
        {table}
      </details>
    </> : rows.length > 0 ? <>
      <div className="ix-subhead">{phrase('较慢的会话 · 显示 {0} 条', [formatMetricValue(rows.length)])}</div>
      {table}
    </> : <p className="ix-chart-note">{phrase('所选时段暂无慢会话明细')}</p>}
  </Panel>;
}

const tokenPieColors = ['#1677ff', '#52c41a', '#722ed1', '#13c2c2', '#faad14', '#8c8c8c'];

function TokenPieChart({ option, onLegendSelectionChange }) {
  const [chart, setChart] = useState(null);
  const observesSize = typeof ResizeObserver !== 'undefined';

  useEffect(() => {
    if (!observesSize || !chart) return undefined;
    const host = chart.getDom();
    const syncSize = () => {
      if (chart.isDisposed()) return;
      const { clientWidth: width, clientHeight: height } = host;
      if (width > 0 && height > 0 && (chart.getWidth() !== width || chart.getHeight() !== height)) {
        chart.resize({ width, height });
      }
    };
    // The wrapper skips its first size notification, which can be the first real resize.
    syncSize();
    const observer = new ResizeObserver(syncSize);
    observer.observe(host);
    return () => observer.disconnect();
  }, [chart, observesSize]);

  return <EChart option={option} style={{ height: 248 }} notMerge autoResize={!observesSize}
    onChartReady={setChart} onEvents={{ legendselectchanged: onLegendSelectionChange }} />;
}

export function InsightTokenDistribution({ rows, sourceNote }) {
  const [selected, setSelected] = useState({});
  const fields = [['inputTokens', 'inputSamples'], ['outputTokens', 'outputSamples']];
  const hasCount = value => Number.isFinite(value) && value >= 0;
  const empty = () => ({ value: 0, inputTokens: null, outputTokens: null });
  const add = (entry, row) => {
    for (const [field] of fields) {
      const value = row[field];
      if (hasCount(value)) {
        entry[field] = (entry[field] ?? 0) + value;
        entry.value += value;
      }
    }
    return entry;
  };
  const byIntent = new Map();
  for (const row of rows || []) {
    const intent = row.intent ?? '';
    byIntent.set(intent, add(byIntent.get(intent) || empty(), row));
  }
  const ranked = [...byIntent].map(([intent, values]) => ({
    id: JSON.stringify(['intent', intent]), intent, ...values,
  }))
    .filter(entry => fields.some(([field]) => entry[field] !== null))
    .sort((a, b) => b.value - a.value);
  if (!ranked.length) return null;
  const partialUsage = rows.some(row => fields.some(([field, samples]) => !hasCount(row[field])
    || (Number.isInteger(row.calls) && Number.isInteger(row[samples]) && row[samples] < row.calls)));
  const items = ranked.slice(0, 5);
  if (ranked.length > 5) items.push({ id: 'other-intents', ...ranked.slice(5).reduce(add, empty()) });
  const total = ranked.reduce((sum, item) => sum + item.value, 0);
  const hasSlices = total > 0;
  const chartItems = items.filter(item => item.value > 0);
  const intentLabels = readableIntentLabels(byIntent.keys(),
    chartItems.some(item => item.id === 'other-intents'));
  const labels = new Map(chartItems.map(item => [item.id, intentLabels.get(item.intent) || phrase('其他意图')]));
  const labelFor = id => labels.get(id) || '';
  const displayedTotal = chartItems.filter(item => selected[item.id] !== false).reduce((sum, item) => sum + item.value, 0);
  const option = {
    animation: !globalThis.matchMedia?.('(prefers-reduced-motion: reduce)').matches,
    animationDuration: 380, color: tokenPieColors,
    legend: hasSlices ? { type: 'scroll', bottom: 5, left: 12, right: 12, icon: 'circle', selected, formatter: labelFor } : undefined,
    tooltip: { show: hasSlices, trigger: 'item', renderMode: 'richText',
      formatter: item => `${labelFor(item.name)}\n${formatMetricValue(item.value)} Token · ${phrase('占已归属用量 {0}', [formatMetricValue(item.value / total, undefined, '%')])}` },
    series: [{ type: 'pie', center: ['50%', '45%'], radius: hasSlices ? '63%' : ['43%', '59%'],
      minShowLabelAngle: 7, label: { show: hasSlices, alignTo: 'edge', edgeDistance: '8%', color: '#344054',
        formatter: item => labelFor(item.name) },
      labelLine: { show: hasSlices, length: 12, length2: 10 }, avoidLabelOverlap: true,
      itemStyle: { borderColor: '#fff', borderWidth: 2 }, silent: !hasSlices,
      data: hasSlices ? chartItems.map(({ id, value }) => ({ name: id, value }))
        : [{ value: 0, itemStyle: { color: '#ebeff4' } }],
    }],
  };
  const responsiveOption = hasSlices ? { baseOption: option, media: [
    { query: { maxWidth: 420 }, option: { legend: { show: false },
      series: [{ center: ['50%', '50%'], label: { show: false }, labelLine: { show: false } }] } },
    { option: { legend: { show: true },
      series: [{ center: ['50%', '45%'], label: { show: true }, labelLine: { show: true } }] } },
  ] } : option;
  return <Panel title="已归属 Token 分布" testId="insight-token-distribution"
    extra={<strong className="ix-evidence-total">
      {partialUsage ? phrase('已记录 {0} Token', [formatMetricValue(total)]) : formatMetricValue(total)}
    </strong>}>
    <div className="ix-token-pie-container">
      <div className="ix-token-pie" role="img" aria-label={phrase('已归属 Token 分布')}>
        <TokenPieChart option={responsiveOption}
          onLegendSelectionChange={event => setSelected(event.selected)} />
        {!hasSlices && <strong className="ix-token-pie__zero">0 Token</strong>}
      </div>
      {hasSlices && <div className="ix-token-pie-legend" role="group" aria-label={phrase('已归属 Token 分布')}>
        {chartItems.map(({ id, value }, index) => <button type="button" key={id}
          aria-pressed={selected[id] !== false} onClick={() => setSelected(previous => ({
            ...previous, [id]: previous[id] === false,
          }))}>
          <span className="ix-token-pie-swatch" style={{ background: tokenPieColors[index] }} />
          <span>{labelFor(id)}</span><strong>{formatMetricValue(value)}</strong>
        </button>)}
      </div>}
    </div>
    {displayedTotal < total && <p className="ix-chart-note" data-testid="insight-token-visible-share">
      {phrase('图中显示 {0} / {1} Token', [formatMetricValue(displayedTotal), formatMetricValue(total)])}
    </p>}
    {partialUsage && <p className="ix-chart-note">{phrase('部分输入或输出用量未记录。')}</p>}
    {sourceNote && <p className="ix-chart-note">{phrase(sourceNote)}</p>}
  </Panel>;
}
