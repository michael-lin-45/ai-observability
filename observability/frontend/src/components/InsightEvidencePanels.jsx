import React, { useState } from 'react';
import Checkbox from 'antd/es/checkbox';
import Select from 'antd/es/select';
import Table from 'antd/es/table';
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
// 页面白名单与 WP-1 的 DEMO_PAGES 对齐：home/account 此前落在兜底分支，直接显示英文路由名。
const displayPage = page => phrase(({
  home: '首页', account: '账户', chat: '聊天', wealth: '理财', transfer: '转账', bills: '账单',
})[page] || page);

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
  const counts = <span className="ix-evidence-total">{phrase('共 {0} 次访问', [formatMetricValue(total)])}</span>;
  // 只有 1 类页面时不再画一条 100% 的满屏进度条：那不是"分布"，读不出任何比较信息。
  if (ranked.length <= 1) {
    const only = ranked[0];
    const visitors = rows.reduce((sum, row) => sum + (row.knownVisitors || 0), 0);
    return <Panel title="页面访问分布" testId="insight-traffic" extra={counts}>
      <div className="ix-kpis ix-kpis--compact ix-kpis--3col" data-testid="insight-traffic-compact" data-page-count="1">
        {[[phrase('访问页面'), displayPage(only.name), '#3975b7'],
          [phrase('访问次数'), formatMetricValue(only.value), '#16877f'],
          [phrase('可识别访客'), rows.every(r => Number.isFinite(r.knownVisitors)) ? formatMetricValue(visitors) : '—', '#7754bc']
        ].map(([label,value,color]) => <div className="ix-kpi" key={label} style={{'--ix-accent':color}}>
          <div className="ix-kpi__top"><span className="ix-kpi__label">{label}</span></div>
          <div className="ix-kpi__value">{value}</div>
        </div>)}
      </div>
    </Panel>;
  }
  const displayed = ranked.slice(0, DISTRIBUTION_LIMIT);
  if (ranked.length > DISTRIBUTION_LIMIT) displayed.push({ name: '其他页面', value: ranked.slice(DISTRIBUTION_LIMIT).reduce((sum, row) => sum + row.value, 0) });
  return <Panel title="页面访问分布" testId="insight-traffic" extra={counts}>
    <div data-testid="insight-traffic-distribution" data-page-count={ranked.length}>
      <NamedCounts items={displayed} unit="次" displayName={displayPage} />
    </div>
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

function parseRouteAgents(raw) {
  if (!raw) return [];
  if (Array.isArray(raw)) return raw.filter(Boolean);
  if (typeof raw === 'string') {
    const trimmed = raw.trim();
    if (!trimmed) return [];
    if (trimmed.startsWith('[')) {
      try {
        const parsed = JSON.parse(trimmed);
        if (Array.isArray(parsed) && parsed.every((item) => typeof item === 'string')) {
          // Single JSON tuple like ["sys","agent"] vs array of keys
          if (parsed.length === 2 && !parsed[0].startsWith('[') && parsed[0] !== 'unassigned') {
            return [trimmed];
          }
          return parsed;
        }
      } catch { /* fall through */ }
    }
    return trimmed.split('||').filter(Boolean);
  }
  return [];
}

function serializeRouteAgents(keys) {
  if (!keys || keys.length === 0) return '';
  if (keys.length === 1) return keys[0];
  return keys.join('||');
}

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
  const selectedKeys = parseRouteAgents(agentFilter).filter(key => agents.has(key));
  const selectedSet = new Set(selectedKeys);
  const scopedRows = selectedSet.size > 0
    ? agentRows.filter(row => (!row.agent && selectedSet.has('unassigned')) || (row.agent && selectedSet.has(routeAgentKey(row))))
    : rows;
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
  const agentOptions = [...agents]
    .sort((a, b) => a[1].localeCompare(b[1]))
    .map(([value, label]) => ({ value, label }));
  const handleAgentChange = (nextValues) => {
    (onRouteAgentChange ?? setLocalAgent)(serializeRouteAgents(nextValues));
  };
  return <Panel title="路由意图分布" testId="insight-intent-evidence">
    <div className="ix-route-overview">
      <span>{phrase('共 {0} 类意图 · {1} 轮', [formatMetricValue(ranking.length), formatMetricValue(total)])}</span>
      {agents.size > 0 && (
        <Select
          mode="multiple"
          allowClear
          maxTagCount="responsive"
          size="small"
          style={{ minWidth: 220, maxWidth: 360 }}
          aria-label={phrase('执行智能体')}
          placeholder={phrase('全部智能体')}
          value={selectedKeys}
          options={agentOptions}
          onChange={handleAgentChange}
          optionRender={(option) => (
            <span style={{ display: 'inline-flex', alignItems: 'center', gap: 6 }}>
              <Checkbox checked={selectedSet.has(option.value)} tabIndex={-1} />
              <span>{option.label}</span>
            </span>
          )}
        />
      )}
    </div>
    {selectedKeys.length > 0 && (
      <p className="ix-route-selected-agent">
        {selectedKeys.map((key) => agents.get(key)).filter(Boolean).join('、')}
      </p>
    )}
    {selectedKeys.length === 0 && unassignedTurns > 0 && attributedTurns > 0 && <p className="ix-chart-note">
      {phrase('已归属智能体 {0} / {1} 轮', [formatMetricValue(attributedTurns), formatMetricValue(total)])}
    </p>}
    {!agents.size && <p className="ix-chart-note">{phrase('暂无智能体归属数据')}</p>}
    <div className="ix-token-distribution ix-route-distribution">
      <DistributionRing ranked={shown.map(item => ({ intent: item.label, value: item.value }))}
        total={total} labelFor={label => label} unit={phrase('轮')} testId="insight-route-ring" />
      <ul role="list" aria-label={phrase('路由意图分布')}>
        {shown.map((intent, index) => <li className="ix-token-share" key={intent.key == null ? 'other:' : 'intent:' + intent.key}>
          <i aria-hidden="true" style={{ background: tokenColors[index % tokenColors.length] }} />
          <span>{intent.label}</span>
          <strong>{formatMetricValue(intent.value)}</strong>
          <small>{formatMetricValue(total > 0 ? intent.value / total : null, undefined, '%')}</small>
        </li>)}
      </ul>
    </div>
    <details className="ix-route-details">
      <summary>{phrase('路由意图明细')}</summary>
      <EvidenceTable rows={sorted} rowKey={row => JSON.stringify([row.system, row.intent])} columns={columns}
        className="ix-table ix-intent-table" width={null} />
    </details>
  </Panel>;
}

function formatSessionDuration(ms) {
  if (!Number.isFinite(ms) || ms < 0) return '—';
  if (ms < 1000) return `${Math.round(ms)} ms`;
  const totalSeconds = Math.round(ms / 1000);
  if (totalSeconds < 60) return phrase('{0} 秒', [(ms / 1000).toFixed(1)]);
  const minutes = Math.floor(totalSeconds / 60);
  const seconds = totalSeconds % 60;
  return seconds > 0 ? phrase('{0} 分 {1} 秒', [minutes, seconds]) : phrase('{0} 分', [minutes]);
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
      { title: '系统', dataIndex: 'system' },
      { title: '耗时', dataIndex: 'durationMs', align: 'right', render: value => <span className="ix-table-value">{formatSessionDuration(value)}</span> },
      numberColumn('轮次', 'turns'),
      ...(canReplay ? [{ title: '会话', key: 'replay', width: 83, render: (_, row) => replay(row) }] : []),
    ]} />;
  return <Panel title="会话耗时" testId="insight-slow-sessions" extra={
    <span className="ix-evidence-total">{phrase('P90 样本 {0} 个会话', [formatMetricValue(measurement.samples)])}</span>
  }>
    <div className="ix-latency-lead"><span>P90</span><strong>{formatSessionDuration(measurement.p90Ms)}</strong></div>
    {rows.length > 3 ? <>
      <ol className="ix-slow-preview">
        {rows.slice(0, 3).map(row => <li key={keyOf(row)}>
          <div>{formatBeijingTime(row.startedAt)}<small className="ix-source-name">{row.system}</small></div>
          <div><strong>{formatSessionDuration(row.durationMs)}</strong>{replay(row)}</div>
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

const tokenColors = ['#2476d8', '#119187', '#735ac6', '#de9120', '#ce5774', '#4689a4', '#839644', '#ac589f', '#58729c', '#b86a36', '#3eada6', '#8c72da'];
function DistributionRing({ ranked, total, labelFor, unit = 'Token', testId = 'insight-token-ring' }) {
  let offset = 0;
  return <svg className="ix-token-ring" viewBox="0 0 160 160" aria-hidden="true" data-testid={testId}>
    <circle cx="80" cy="80" r="62" fill="none" stroke="#edf2f7" strokeWidth="26" />
    {total > 0 && ranked.map(({ intent, value }, index) => {
      const share = 100 * value / total;
      const start = offset;
      offset += share;
      return value > 0 && <circle key={intent} cx="80" cy="80" r="62" fill="none" pathLength="100"
        transform="rotate(-90 80 80)" stroke={tokenColors[index % tokenColors.length]} strokeWidth="26"
        strokeDasharray={`${share} ${100 - share}`} strokeDashoffset={-start}>
        <title>{labelFor(intent)} · {formatMetricValue(value)} {unit} · {formatMetricValue(value / total, undefined, '%')}</title>
      </circle>;
    })}
    <text x="80" y="78" textAnchor="middle" fill="#17395f" fontWeight="700" fontSize={String(total).length > 7 ? 11 : 15}>{formatMetricValue(total)}</text>
    <text x="80" y="96" textAnchor="middle" fill="#61758c" fontSize="11">{unit}</text>
  </svg>;
}

const fields = [['inputTokens', 'inputSamples'], ['outputTokens', 'outputSamples']];
const hasCount = value => Number.isFinite(value) && value >= 0;
function rankIntents(rows) {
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
  const ranked = [...byIntent].map(([intent, values]) => ({ intent, ...values }))
    .filter(entry => fields.some(([field]) => entry[field] !== null))
    .sort((a, b) => b.value - a.value);
  return { ranked, byIntent };
}

export function tokenIntentColors(rows) {
  return new Map(rankIntents(rows).ranked.map(({ intent }, index) => [intent, tokenColors[index % tokenColors.length]]));
}

export function InsightTokenDistribution({ rows, sourceNote }) {
  const { ranked, byIntent } = rankIntents(rows);
  if (!ranked.length) return null;
  const partialUsage = rows.some(row => fields.some(([field, samples]) => !hasCount(row[field])
    || (Number.isInteger(row.calls) && Number.isInteger(row[samples]) && row[samples] < row.calls)));
  const total = ranked.reduce((sum, item) => sum + item.value, 0);
  const intentLabels = readableIntentLabels(byIntent.keys(), false);
  const labelFor = intent => intentLabels.get(intent) || phrase('其他意图');
  return <Panel title="已归属 Token 分布" testId="insight-token-distribution"
    extra={<strong className="ix-evidence-total">
      {partialUsage ? phrase('已记录 {0} Token', [formatMetricValue(total)]) : formatMetricValue(total)}
    </strong>}>
    <div className="ix-token-distribution">
      <DistributionRing ranked={ranked} total={total} labelFor={labelFor} />
      <div data-testid="insight-token-bars" role="list">
        {ranked.map((item, index) => <div className="ix-token-share" role="listitem" key={item.intent}>
          <i aria-hidden="true" style={{ background: tokenColors[index % tokenColors.length] }} />
          <span>{labelFor(item.intent)}</span>
          <strong>{formatMetricValue(item.value)}</strong>
          <small>{formatMetricValue(total ? item.value / total : null, undefined, '%')}</small>
        </div>)}
      </div>
    </div>
    {partialUsage && <p className="ix-chart-note">{phrase('部分输入或输出用量未记录。')}</p>}
    {sourceNote && <p className="ix-chart-note">{phrase(sourceNote)}</p>}
  </Panel>;
}
