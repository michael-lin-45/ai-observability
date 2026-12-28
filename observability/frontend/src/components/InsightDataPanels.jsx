import React, { useEffect, useMemo, useRef, useState } from 'react';
import Table from 'antd/es/table';
import Dropdown from 'antd/es/dropdown';
import Select from 'antd/es/select';
import Checkbox from 'antd/es/checkbox';
import EChart from './charts/EChart';
import { InsightComposition, readableIntentLabels, tokenIntentColors } from './InsightEvidencePanels';
import { Panel } from './insightPresentation';
import { toIntentLabel } from '../services/confusionStats';
import { formatMetricValue } from '../services/insightAdapters';
import { formatBeijingTime } from '../utils/time';
import { getActiveLocale } from '../i18n/locale';
import { localizeColumns, phrase } from '../i18n/phrases';
import { openTraceDetail } from '../utils/nav';

const palette = ['#5470c6', '#91cc75', '#fac858', '#ee6666', '#73c0de', '#9a60b4'];
const numeric = (title, dataIndex, unit) => ({
  title, dataIndex, align: 'right',
  render: value => <span className="ix-table-value">{formatMetricValue(value, undefined, unit)}</span>,
});

function dataTableProps(rows, rowKey) {
  return { className: 'ix-table', dataSource: rows, rowKey,
    pagination: rows.length > 10 ? { pageSize: 10, hideOnSinglePage: true } : false };
}

export function InsightTrend({ title, observations, labels, unit, testId, window, scopeLabel, plotSinglePoint = false }) {
  const [selected, setSelected] = useState(null);
  const [focusSamples, setFocusSamples] = useState(false);
  const [seriesSelections, setSeriesSelections] = useState({});
  const available = observations?.filter(series => labels[series.metricId] && series.points?.length > 0) || [];
  if (!available.length) return null;
  const keys = [...new Set(available.map(row => row.metricId))];
  const active = keys.includes(selected) ? selected : keys[0];
  const metricLabel = phrase(labels[active]);
  const distinctLabel = metricLabel !== phrase(title);
  const singleMetricLabel = keys.length === 1 && distinctLabel;
  const selectedSeries = available.filter(series => series.metricId === active);
  const singleObservation = selectedSeries.every(series => series.points.length === 1);
  // 稀疏点折线只会在空白坐标系里拖出一条几乎水平的线；<= 3 个有效点改用柱状图。
  const observedPoints = selectedSeries.reduce((sum, series) => sum + (series.points?.length || 0), 0);
  const sparseTimeline = observedPoints > 1 && observedPoints <= 3;
  const showChart = plotSinglePoint || !singleObservation;
  const showLegend = selectedSeries.length > 1;
  const pointTimes = selectedSeries.flatMap(series => series.points.map(point => Date.parse(point.at)));
  const firstPoint = Math.min(...pointTimes);
  const lastPoint = Math.max(...pointTimes);
  const from = Date.parse(window?.from);
  const to = Date.parse(window?.to);
  const scoped = Number.isFinite(from) && Number.isFinite(to) && from < to;
  const canFocus = showChart && scoped && lastPoint > firstPoint && lastPoint - firstPoint < to - from;
  const rangeStart = scoped && !(canFocus && focusSamples) ? from : firstPoint;
  const rangeEnd = scoped && !(canFocus && focusSamples) ? to : lastPoint;
  const allSeries = selectedSeries.map((series, index) => {
    const color = palette[index % palette.length];
    const points = series.points.flatMap((point, i) => {
      const time = Date.parse(point.at);
      const previous = Date.parse(series.points[i - 1]?.at);
      const value = unit === '%' ? point.value * 100 : point.value;
      return time - previous > 300000 ? [[previous + 300000, null], [time, value]] : [[time, value]];
    });
    const identity = [series.model, series.system].filter(Boolean).join(' · ');
    const duplicate = selectedSeries.some((other, i) => i !== index && other.model === series.model && other.system === series.system);
    const slice = scopeLabel ? scopeLabel(series.scope) : duplicate ? Object.entries(series.scope || {}).filter(([key]) => key !== 'system_key')
      .map(([, value]) => value).join(' · ') : '';
    const name = [identity, slice].filter(Boolean).join(' · ') || `${phrase('系列')} ${index + 1}`;
    return {
      name,
      color,
      type: sparseTimeline ? 'bar' : 'line',
      symbol: 'emptyCircle',
      symbolSize: singleObservation ? 9 : 5,
      itemStyle: { color },
      lineStyle: { width: 2, color },
      connectNulls: false,
      showSymbol: true,
      barMaxWidth: 36,
      ...(sparseTimeline
        ? { data: series.points.map(point => [Date.parse(point.at), unit === '%' ? point.value * 100 : point.value]) }
        : { data: points }),
    };
  });
  const allNames = allSeries.map(item => item.name);
  const rawPicked = seriesSelections[active] || [];
  const pickedNames = rawPicked.filter(name => allNames.includes(name));
  const pickedSet = pickedNames.length > 0 && pickedNames.length < allNames.length ? new Set(pickedNames) : null;
  const visibleSeries = pickedSet ? allSeries.filter(item => pickedSet.has(item.name)) : allSeries;
  const setMetricSeries = (nextNames) => {
    const valid = [...new Set((nextNames || []).filter(name => allNames.includes(name)))];
    const normalized = valid.length === 0 || valid.length >= allNames.length ? [] : valid;
    setSeriesSelections(prev => ({ ...prev, [active]: normalized }));
  };
  const toggleSeriesChip = (name) => {
    const current = pickedSet ? [...pickedSet] : [...allNames];
    const next = current.includes(name) ? current.filter(item => item !== name) : [...current, name];
    setMetricSeries(next);
  };
  const chart = {
    color: palette,
    animation: false,
    grid: { top: 24, left: 66, right: 40, bottom: 36 },
    tooltip: { trigger: 'axis', axisPointer: { type: 'line' }, renderMode: 'richText',
      valueFormatter: value => formatMetricValue(value, unit === '%' ? '%' : undefined, unit) },
    xAxis: { type: 'time', axisPointer: { label: { formatter: ({ value }) => formatBeijingTime(value) } },
      min: rangeStart === rangeEnd ? rangeStart - 150000 : rangeStart,
      max: rangeStart === rangeEnd ? rangeEnd + 150000 : rangeEnd, axisLabel: { hideOverlap: true, fontSize: 11,
        formatter: value => formatBeijingTime(value).slice(rangeEnd - rangeStart > 43200000 ? 5 : 11, 16) } },
    yAxis: { type: 'value', name: unit === ' Token' || unit === '%' ? undefined : unit?.trim(), nameGap: 12, min: 0,
      max: unit === '%' ? 100 : undefined,
      axisLabel: { fontSize: 11, formatter: unit === '%' ? '{value}%' : undefined },
      minInterval: unit === ' Token' ? 1 : undefined,
      splitLine: { lineStyle: { color: '#e5edf4', type: 'dashed' } } },
    series: visibleSeries.map(({ color: _color, ...seriesOption }) => seriesOption),
  };
  const seriesOptions = allSeries.map(item => ({ value: item.name, label: item.name, color: item.color }));
  return (
    <Panel title={title} testId={testId} extra={(keys.length > 1 || canFocus || singleMetricLabel) && <span className="ix-chart-controls">
      {singleMetricLabel && <span className="ix-period-tag">{metricLabel}</span>}
      {canFocus && <button type="button" className="ix-action-link" aria-pressed={focusSamples}
        onClick={() => setFocusSamples(value => !value)}>{phrase('聚焦有采样区间')}</button>}
      {keys.length > 1 && <select className="ix-select"
        aria-label={phrase('选择指标')} value={active} onChange={event => setSelected(event.target.value)}>
        {keys.map(metric => <option key={metric} value={metric}>{phrase(labels[metric])}</option>)}
      </select>}
    </span>}>
      {!showChart ? (
        <div className="ix-observations">
          {selectedSeries.map((series, index) => {
            const point = series.points[0];
            return <div className="ix-observation" key={index}>
              <div>{allSeries[index].name}</div>
              <strong>{formatMetricValue(point.value, undefined, unit)}</strong>
              <small>{formatBeijingTime(point.at)}</small>
            </div>;
          })}
        </div>
      ) : <>
        <div className="ix-trend-canvas" role="img" aria-label={distinctLabel ? `${phrase(title)} · ${metricLabel}` : metricLabel}>
          <EChart option={chart} style={{ height: 248 }} notMerge />
        </div>
        {!showLegend && allSeries[0].name && (
          <div className="ix-trend-source" style={{ '--ix-trend-color': palette[0] }}>
            {allSeries[0].name}
          </div>
        )}
        {showLegend && (
          <div className="ix-trend-legend-bar" data-testid="trend-series-legend">
            <div className="ix-trend-chips" role="group" aria-label={phrase('筛选系列')}>
              {allSeries.map(item => {
                const isVisible = !pickedSet || pickedSet.has(item.name);
                return (
                  <button
                    key={item.name}
                    type="button"
                    className={`ix-trend-chip${isVisible ? '' : ' ix-trend-chip--hidden'}`}
                    aria-pressed={isVisible}
                    onClick={() => toggleSeriesChip(item.name)}
                    title={item.name}
                  >
                    <span className="ix-trend-chip__dot" style={{ borderColor: item.color }} aria-hidden="true" />
                    <span className="ix-trend-chip__label">{item.name}</span>
                  </button>
                );
              })}
            </div>
            <Select
              mode="multiple"
              allowClear
              showSearch
              size="small"
              maxTagCount={0}
              maxTagPlaceholder={() => phrase('已选 {0}/{1}', [visibleSeries.length, allSeries.length])}
              className="ix-trend-series-select"
              aria-label={phrase('筛选系列')}
              placeholder={phrase('全部系列（{0}）', [allSeries.length])}
              value={pickedSet ? [...pickedSet] : []}
              onChange={setMetricSeries}
              options={seriesOptions}
              optionFilterProp="label"
              optionRender={(option) => {
                const checked = !pickedSet || pickedSet.has(option.value);
                return (
                  <span style={{ display: 'inline-flex', alignItems: 'center', gap: 6 }}>
                    <Checkbox checked={checked} tabIndex={-1} style={{ pointerEvents: 'none' }} />
                    <span className="ix-trend-chip__dot" style={{ borderColor: option.data.color }} aria-hidden="true" />
                    <span>{option.label}</span>
                  </span>
                );
              }}
              popupMatchSelectWidth={false}
              dropdownStyle={{ minWidth: 260 }}
            />
          </div>
        )}
      </>}
      {showChart && scoped && <p className="ix-chart-note">
        {phrase('采样范围 {0} 至 {1}。空白处暂无采样。', [formatBeijingTime(firstPoint), formatBeijingTime(lastPoint)])}
      </p>}
    </Panel>
  );
}

export function InsightOverviewCards({ entries }) {
  return <div className="ix-kpis ix-kpis--compact ix-kpis--3col">
    {entries.map(([label, value, accent]) => (
      <div className="ix-kpi" key={label} style={{ '--ix-accent': accent }}>
        <div className="ix-kpi__top"><span className="ix-kpi__label">{phrase(label)}</span></div>
        <div className="ix-kpi__value">{value == null ? '—' : formatMetricValue(value)}</div>
      </div>
    ))}
  </div>;
}

export function InsightIntentUsage({ rows }) {
  if (!rows?.length) return null;
  const colors = tokenIntentColors(rows);
  const intentLabels = readableIntentLabels(rows.map(row => row.intent ?? ''), false);
  const columns = [
    { title: '意图', dataIndex: 'intent', render: code => (
      <strong className="ix-intent-name" style={{ '--intent-color': colors.get(code ?? '') ?? '#73849a' }}>
        {intentLabels.get(code ?? '')}
      </strong>) },
    { title: '模型', dataIndex: 'model', render: (value, row) => <><strong>{value}</strong><small className="ix-source-name">{row.system}</small></> },
    ...[['输入 Token', 'inputTokens', 'inputSamples'], ['输出 Token', 'outputTokens', 'outputSamples']]
      .map(([title, dataIndex, samples]) => ({ ...numeric(title, dataIndex), render: (value, row) => (
        <span className="ix-table-value">{formatMetricValue(value)}
          {row[samples] > 0 && row[samples] < row.calls && <small>{phrase('{0}/{1} 次有用量', [row[samples], row.calls])}</small>}
        </span>
      ) })),
  ];
  return <Panel title="按意图与模型拆解" testId="insight-intent-usage">
    <Table {...dataTableProps(rows, row => JSON.stringify([row.system, row.intent, row.model]))}
      columns={localizeColumns(columns)} scroll={{ x: 500 }} />
  </Panel>;
}

const callKinds = ['all', 'RAG', 'TOOL', 'SKILL', 'MCP'];
const callKindStyles = {
  RAG: { label: '知识检索（RAG）', color: '#347bc4' }, TOOL: { label: '工具函数（TOOL）', color: '#16828a' },
  SKILL: { label: '技能（SKILL）', color: '#7437b5' }, MCP: { label: '连接工具（MCP）', color: '#b36b04' },
};

function unrecordedOutcomes({ calls, outcomes }) {
  if (!Number.isInteger(calls) || !Number.isInteger(outcomes) || outcomes < 0 || outcomes > calls) return null;
  return calls - outcomes;
}

export function InsightCallLedger({
  rows, failureTraces = [], callType, onCallTypeChange, callPage, onCallPageChange, onOpenFailure, onCallsReady,
}) {
  const [localType, setLocalType] = useState('all');
  const menuOrigin = useRef(null);
  const hasRows = Array.isArray(rows);
  useEffect(() => {
    if (!hasRows || !onCallsReady) return undefined;
    const frame = window.requestAnimationFrame(onCallsReady);
    return () => window.cancelAnimationFrame(frame);
  }, [hasRows, onCallsReady]);
  if (!hasRows) return null;
  const selected = onCallTypeChange ? (callKinds.includes(callType) ? callType : 'all') : localType;
  const displayed = selected === 'all' ? rows : rows.filter(row => row.kind === selected);
  const showUnrecorded = displayed.some(row => unrecordedOutcomes(row) > 0);
  const identity = row => JSON.stringify([row.system, row.kind, row.name]);
  const table = dataTableProps(displayed, identity);
  const requestedPage = Number(callPage);
  const currentPage = Number.isSafeInteger(requestedPage) && requestedPage > 0 ? requestedPage : 1;
  const pagination = table.pagination && onCallPageChange ? {
    ...table.pagination,
    current: Math.min(currentPage, Math.ceil(displayed.length / table.pagination.pageSize)),
    onChange: onCallPageChange,
  } : table.pagination;
  const traceIdsByCall = new Map(failureTraces.map(row => [identity(row), row.traceIds]));
  const columns = [
    { title: '调用对象', dataIndex: 'name', render: (value, row) => <><strong>{value}</strong><small className="ix-source-name">{row.system}</small></> },
    { title: '类型', dataIndex: 'kind', render: value => <span className="ix-neutral-tag" data-kind={value}>{value}</span> },
    numeric('调用次数', 'calls'),
    { title: '已记录成功', key: 'successes', align: 'right', render: (_, row) => row.outcomes ? row.succeeded : '—' },
    { title: '已记录失败', key: 'failures', align: 'right', render: (_, row) => {
      const traceIds = traceIdsByCall.get(identity(row));
      if (!traceIds?.length) return row.outcomes ? row.failed : '—';
      return <span className="ix-failure-links">
        <span>{formatMetricValue(row.failed)}</span>
        <Dropdown trigger={['click']} onOpenChange={open => {
          if (open) menuOrigin.current = window.scrollY;
        }} menu={{
          items: traceIds.map(id => ({ key: id, label: `Trace ${id.slice(0, 12)}…` })),
          onClick: ({ key }) => {
            if (onOpenFailure) onOpenFailure(key, row.system, menuOrigin.current ?? window.scrollY);
            else openTraceDetail(key, { sourceSystemKey: row.system });
          },
        }}>
          <button className="ix-action-link" type="button">
            {phrase('查看 {0} 条链路', [formatMetricValue(traceIds.length)])}
          </button>
        </Dropdown>
      </span>;
    } },
    ...(showUnrecorded ? [{ title: '结果未记录', key: 'unrecorded', align: 'right',
      render: (_, row) => formatMetricValue(unrecordedOutcomes(row)) }] : []),
    { ...numeric('P95 耗时', 'latencyP95', ' ms'), render: (value, row) => (
      <div className="ix-p95-value">
        <span className="ix-table-value">{formatMetricValue(value, undefined, ' ms')}</span>
        {Number.isFinite(value) && Number.isInteger(row.latencySamples) && <small className="ix-source-name">
          {phrase('{0} 个时延样本', [formatMetricValue(row.latencySamples)])}
        </small>}
      </div>
    ) },
  ];
  const count = displayed.reduce((sum, row) => sum + row.calls, 0);
  const kindCounts = new Map();
  for (const row of rows) {
    if (Number.isFinite(row.calls) && row.calls > 0 && Object.hasOwn(callKindStyles, row.kind)) {
      kindCounts.set(row.kind, (kindCounts.get(row.kind) || 0) + row.calls);
    }
  }
  const callMix = [...kindCounts].map(([kind, value]) => ({ ...callKindStyles[kind], value }))
    .sort((a, b) => b.value - a.value);
  return <Panel title="调用明细" testId="insight-call-ledger" extra={
    <span className="ix-chart-note">{phrase('已记录调用 {0} 次', [formatMetricValue(count)])}</span>
  }>
    <InsightComposition title="全部调用类型分布" parts={callMix} testId="insight-call-mix" />
    <div className="ix-subtabs ix-dimension-toolbar" role="group" aria-label={phrase('调用类型')}>
      {callKinds.map(kind => <button key={kind} type="button" aria-pressed={selected === kind}
        className={`ix-subtab ix-perf-dimension${selected === kind ? ' ix-subtab--active' : ''}`}
        onClick={() => {
          if (kind !== selected) (onCallTypeChange || setLocalType)(kind);
        }}>{kind === 'all' ? phrase('全部') : kind}</button>)}
    </div>
    {displayed.some(row => row.kind === 'RAG' && row.calls > 0) && (
      <p className="ix-chart-note">{phrase('调用明细按执行记录所属系统汇总。共享检索的阶段指标按指标来源单独展示。')}</p>
    )}
    <Table {...table} pagination={pagination}
      columns={localizeColumns(columns)} scroll={{ x: showUnrecorded ? 785 : 700 }}
      locale={{ emptyText: selected === 'all'
        ? phrase('所选时段暂无调用记录')
        : phrase('所选时段暂无 {0} 调用记录', [selected]) }} />
  </Panel>;
}

const cohortStages = [['entered', '进入会话'], ['withTurn', '产生对话'], ['withResponse', '有回复记录'], ['completed', '回复已完成']];
// 三步口径：合并了旧的「点击购买 / 进入购买流程」与「模拟订单受理 / 实际成交」两组重复台阶。
// 分母是**推荐轮次**，不是单张产品卡：一轮推荐 3 个产品、买成 1 个 = 100%，不是 33.3%。
const purchaseStages = [
  ['impressions', '产品曝光', '搜索结果卡片曝光', 'BUS-017'],
  ['clicks', '点击购买', '搜索结果卡片点击 / 办理启动', 'BUS-017 / BUS-009'],
  ['succeeded', '购买成功', '业务跳转转化率（含模拟受理）', 'BUS-012'],
];
const funnelColors = ['#1677ff', '#722ed1', '#13c2c2', '#52c41a', '#faad14'];

function funnelStageColumn(selectedStage, selectStage) {
  return { title: '环节', dataIndex: 'name', render: (name, row) => row.count == null
    ? <span className="ix-table-metric">{phrase(name)}</span>
    : <button className="ix-action-link" type="button" aria-pressed={row.key === selectedStage}
      onClick={() => selectStage(previous => previous === row.key ? null : row.key)}>{phrase(name)}</button> };
}

function FunnelStageChart({ rows, base, selectedStage, selectStage, label, testId }) {
  const motion = !globalThis.matchMedia?.('(prefers-reduced-motion: reduce)').matches;
  const countFirst = getActiveLocale() === 'en-US';
  const chartHeight = 248;
  const inset = 16;
  const stageGap = 3;
  const wideLayout = { left: '5%', width: '64%', label: { show: true }, labelLine: { show: true } };
  const compactLayout = { left: '14%', width: '72%', label: { show: false }, labelLine: { show: false } };
  const stageHeight = (chartHeight - inset * 2 - stageGap * (rows.length - 1)) / rows.length;
  const data = rows.map(row => ({ id: row.key, name: phrase(row.name), value: row.count,
    itemStyle: { height: stageHeight, borderColor: '#faad14', borderWidth: selectedStage === row.key ? 2 : 0 } }));
  // The funnel renderer uses the next width for each segment's lower edge.
  // Close the measured path at its last observed width.
  data.push({ id: 'layout-end', value: rows.at(-1)?.count ?? 0, itemStyle: { height: 0, opacity: 0 },
    label: { show: false }, labelLine: { show: false }, tooltip: { show: false }, emphasis: { disabled: true } });
  const option = {
    animation: motion, animationDuration: 460, animationDurationUpdate: 260,
    color: funnelColors,
    tooltip: { trigger: 'item', renderMode: 'richText', valueFormatter: value => formatMetricValue(value) },
    series: [{ type: 'funnel', min: 0, max: base, minSize: 0, maxSize: '100%', sort: 'none',
      ...wideLayout, top: inset, bottom: inset, gap: stageGap,
      label: { position: 'right', color: '#262626', fontSize: 11, width: 120, overflow: 'truncate',
        formatter: ({ name, value }) => {
          if (value == null) return '';
          const count = formatMetricValue(value);
          return countFirst ? `${count} · ${name}` : `${name} · ${count}`;
        } },
      labelLine: { show: true, length: 8, length2: 8 },
      emphasis: { itemStyle: { shadowBlur: 12, shadowColor: '#21488655' } },
      data,
    }],
  };
  const responsiveOption = { baseOption: option, media: [
    { query: { maxWidth: 350 }, option: { series: [compactLayout] } },
    { option: { series: [wideLayout] } },
  ] };
  const toggleStage = key => selectStage(previous => previous === key ? null : key);
  return <div className="ix-chart-surface ix-funnel-surface" data-testid={testId}>
    <div role="img" aria-label={phrase(label)}>
      <EChart option={responsiveOption} style={{ height: chartHeight }} onEvents={{ click: event => {
        const key = event.data?.id;
        if (rows.some(row => row.key === key)) toggleStage(key);
      } }} />
    </div>
    <div className="ix-funnel-legend" role="group" aria-label={phrase('环节')}>
      {rows.map((row, index) => <button key={row.key} type="button" aria-pressed={row.key === selectedStage}
        disabled={row.count == null} onClick={() => toggleStage(row.key)}>
        <span className="ix-funnel-legend__swatch" style={{ backgroundColor: funnelColors[index] }} />
        <span>{phrase(row.name)}</span>{' '}<strong>{formatMetricValue(row.count)}</strong>
      </button>)}
    </div>
  </div>;
}

function StageDropChart({ rows, selectedStage, selectStage, title = '分步流失率（相对前一漏斗步骤）', periodLabel }) {
  const stages = rows.slice(1).flatMap((row, index) => {
    const { name: previousName, count: previous } = rows[index];
    if (!(previous > 0) || row.count == null) return [];
    const dropped = previous - row.count;
    return [{ ...row, previousName, previous, dropped, value: dropped / previous * 100 }];
  });
  if (!stages.length) return null;
  const percent = value => formatMetricValue(value, '%', '%');
  const sample = stage => `${formatMetricValue(stage.dropped)}/${formatMetricValue(stage.previous)}`;
  const transition = stage => `${phrase(stage.previousName)} → ${phrase(stage.name)}`;
  // 自适应上限：11% 的柱子在锁死 100% 的坐标系里只有一小截，读者会误以为"几乎没有流失"。
  const peak = Math.max(...stages.map(stage => stage.value));
  const yMax = Math.max(20, Math.min(100, Math.ceil(peak * 1.3)));
  const detailValueLabel = { formatter: item => `${percent(item.value)}\n${sample(stages[item.dataIndex])}` };
  const accessibleLabel = [phrase(title), ...stages.map(stage =>
    phrase('{0}，{1}（{2}）', [transition(stage), percent(stage.value), sample(stage)]))].join(' · ');
  const wideGrid = { top: 40, left: 48, right: 20, bottom: 38 };
  const wideLabels = { interval: 0, hideOverlap: true, fontSize: 11, width: 150, overflow: 'truncate', lineHeight: 14 };
  const wrappedLabels = { hideOverlap: false, overflow: 'break', fontSize: 11, lineHeight: 14 };
  const option = {
    animation: !globalThis.matchMedia?.('(prefers-reduced-motion: reduce)').matches,
    grid: wideGrid,
    tooltip: { trigger: 'axis', renderMode: 'richText', confine: true, axisPointer: { type: 'shadow' },
      formatter: ([item]) => {
        const stage = stages[item?.dataIndex];
        return stage ? `${transition(stage)}\n${phrase(title)} ${percent(stage.value)}（${sample(stage)}）` : '';
      } },
    xAxis: { type: 'category', data: stages.map(stage => phrase(stage.name)), axisTick: { show: false },
      axisLabel: wideLabels },
    yAxis: { type: 'value', min: 0, max: yMax, axisLabel: { formatter: '{value}%' },
      splitLine: { lineStyle: { color: '#e7ebf1' } } },
    series: [{ type: 'bar', name: phrase(title), barMaxWidth: 36,
      label: { show: true, position: 'top', color: '#344054', fontSize: 11, lineHeight: 14, ...detailValueLabel },
      data: stages.map(stage => ({ id: stage.key, value: stage.value, itemStyle: {
        color: stage.value > 0 ? funnelColors[4] : funnelColors[3],
        borderColor: '#6623a8', borderWidth: selectedStage === stage.key ? 2 : 0, borderRadius: [4, 4, 0, 0],
      } })),
    }],
  };
  const responsiveOption = { baseOption: option, media: [
    { query: { maxWidth: 350 }, option: {
      grid: { ...wideGrid, left: 39, right: 10, bottom: 56 },
      xAxis: { axisLabel: { ...wrappedLabels, width: 66 } },
      series: [{ label: detailValueLabel }],
    } },
    { query: { maxWidth: 260 }, option: {
      grid: { bottom: 66 },
      xAxis: { axisLabel: { fontSize: 10, width: 46 } },
      series: [{ label: { formatter: item => percent(item.value) } }],
    } },
    { option: { grid: wideGrid, xAxis: { axisLabel: wideLabels }, series: [{ label: detailValueLabel }] } },
  ] };
  return <Panel title={title} extra={periodLabel
    ? <span className="ix-period-tag" data-testid="insight-stage-drop-period">{phrase(periodLabel)}</span>
    : undefined}>
    <div role="img" aria-label={accessibleLabel} data-testid="insight-stage-drop-chart">
      <EChart option={responsiveOption} style={{ height: 248 }} notMerge onEvents={{ click: event => {
        const key = event.data?.id;
        if (key) selectStage(previous => previous === key ? null : key);
      } }} />
    </div>
  </Panel>;
}

function StageRetentionChart({ rows, base, selectedStage, selectStage, title, periodLabel }) {
  const stages = rows.map(row => ({
    key: row.key,
    name: row.name,
    count: row.count ?? 0,
    value: base > 0 ? Number((((row.count ?? 0) / base) * 100).toFixed(2)) : 0,
  }));
  const option = {
    animation: !globalThis.matchMedia?.('(prefers-reduced-motion: reduce)').matches,
    grid: { top: 40, left: 48, right: 20, bottom: 38 },
    tooltip: {
      trigger: 'axis',
      renderMode: 'richText',
      confine: true,
      axisPointer: { type: 'shadow' },
      formatter: ([item]) => {
        const stage = stages[item?.dataIndex];
        return stage
          ? `${phrase(stage.name)}\n${phrase('相对产品曝光')} ${stage.value}%（${formatMetricValue(stage.count)}/${formatMetricValue(base)}）`
          : '';
      },
    },
    xAxis: {
      type: 'category',
      data: stages.map(s => phrase(s.name)),
      axisTick: { show: false },
      axisLabel: { interval: 0, fontSize: 11 },
    },
    yAxis: {
      type: 'value',
      min: 0,
      max: 100,
      axisLabel: { formatter: '{value}%' },
      splitLine: { lineStyle: { color: '#e7ebf1' } },
    },
    series: [{
      type: 'bar',
      name: phrase(title),
      barMaxWidth: 42,
      label: {
        show: true,
        position: 'top',
        color: '#344054',
        fontSize: 11,
        lineHeight: 14,
        formatter: ({ dataIndex }) => {
          const s = stages[dataIndex];
          return s ? `${s.value}%\n${formatMetricValue(s.count)}/${formatMetricValue(base)}` : '';
        },
      },
      data: stages.map((stage, index) => ({
        id: stage.key,
        value: stage.value,
        itemStyle: {
          color: funnelColors[index % funnelColors.length],
          borderColor: '#6623a8',
          borderWidth: selectedStage === stage.key ? 2 : 0,
          borderRadius: [4, 4, 0, 0],
        },
      })),
    }],
  };
  return (
    <Panel title={title} extra={<span className="ix-period-tag">{phrase(periodLabel || '所选时段内')}</span>}>
      <div role="img" aria-label={phrase(title)} data-testid="insight-stage-drop-chart">
        <EChart option={option} style={{ height: 248 }} notMerge onEvents={{ click: event => {
          const key = event.data?.id;
          if (key) selectStage(previous => previous === key ? null : key);
        } }} />
      </div>
    </Panel>
  );
}

export function InsightWealthPurchaseFunnel({ counts, nearby, diagnostics, periodLabel }) {
  const [selectedStage, selectStage] = useState(null);
  const base = counts?.impressions;
  const hasData = base > 0;
  if (!hasData) {
    const message = base === 0
      ? phrase('所选时段记录到 {0} 次可关联的产品曝光。', [formatMetricValue(base)])
      : phrase('暂未取得产品购买数据。');
    const nearbyRounds = base === 0 && nearby?.impressions > 0 ? nearby : null;
    return <Panel title="产品购买漏斗" testId="insight-wealth-purchase">
      <p className="ix-chart-note" data-testid="insight-product-purchase-empty">{message}</p>
      {base === 0 && (
        <p className="ix-chart-note">
          {phrase('仅统计经受信任通道上报的产品推荐卡曝光；若本时段未触发产品推荐，漏斗为空是真实结果，不是缺数。')}
        </p>
      )}
      {/* ★ 0 必须能被解释：读者要分得清「从没推荐过」和「推荐发生在所选时段之外」。 */}
      {nearbyRounds && (
        <p className="ix-chart-note" data-testid="insight-product-purchase-nearby">
          {phrase('最近 {0} 小时内有 {1} 个推荐轮次记录到产品曝光，最近一次在 {2}，不在当前所选时段内；把时间范围切到更大窗口即可看到漏斗。', [
            formatMetricValue(nearbyRounds.hours),
            formatMetricValue(nearbyRounds.impressions),
            formatBeijingTime(nearbyRounds.lastImpressionAt),
          ])}
        </p>
      )}
    </Panel>;
  }
  const rows = purchaseStages.map(([key, name, reference, metricId], index) => {
    const count = counts[key];
    const previous = index > 0 ? counts[purchaseStages[index - 1][0]] : 0;
    return { key, name, count, reference, metricId, conversion: previous > 0 ? count / previous : null };
  });
  const detailsTitle = phrase('产品购买明细');
  const columns = [
    funnelStageColumn(selectedStage, selectStage),
    { ...numeric('推荐轮次数', 'count'), render: value => value == null
      ? <span className="ix-purchase-waiting">{phrase('未取得')}</span>
      : <span className="ix-table-value">{formatMetricValue(value)}</span> },
    { title: '较上一步转化率', dataIndex: 'conversion', align: 'right',
      render: value => formatMetricValue(value, undefined, '%') },
    { title: '对应业务指标', key: 'reference', render: (_, row) => <>
      {phrase(row.reference)}{diagnostics && <small className="ix-source-name">{row.metricId}</small>}
    </> },
  ];
  return <div className="ix-stack" data-testid="insight-wealth-purchase" data-product-purchase="1">
    <div className="ix-report-grid">
      <Panel title="产品购买漏斗" extra={<span className="ix-chart-note">{phrase(periodLabel || '所选时段内')}</span>}>
        <FunnelStageChart rows={rows} base={base} selectedStage={selectedStage} selectStage={selectStage}
          label="产品购买漏斗" testId="insight-purchase-funnel-chart" />
      </Panel>
      <StageRetentionChart rows={rows} base={base} selectedStage={selectedStage} selectStage={selectStage}
        title="各环节转化留存率" periodLabel={periodLabel} />
    </div>
    {diagnostics && <Panel title={detailsTitle}>
      <Table {...dataTableProps(rows, 'key')} aria-label={detailsTitle}
        columns={localizeColumns(columns)} scroll={{ x: 525 }}
        rowClassName={row => row.key === selectedStage ? 'ix-funnel-row--selected' : ''} />
      <p className="ix-chart-note">{phrase('按同一批推荐轮次去重统计：一轮推荐展示多个产品也只记 1 次。')}</p>
    </Panel>}
  </div>;
}

export function InsightSessionCohort({ cohort, periodLabel, diagnostics }) {
  const [selectedStage, setSelectedStage] = useState(null);
  const totals = useMemo(() => cohortStages.map(([key, name]) => ({
    key, name, count: (cohort || []).reduce((sum, row) => sum + row[key], 0),
  })), [cohort]);
  if (!totals[0].count) return null;
  const base = totals[0].count;
  const rows = totals.map((stage, index) => {
    const prev = totals[index - 1]?.count;
    return { ...stage, rate: stage.count / base, drop: prev > 0 ? (prev - stage.count) / prev : null };
  });
  const detailsTitle = phrase('会话进展明细');
  const columns = [
    { title: '环节', dataIndex: 'name', render: name => <span>{phrase(name)}</span> }, numeric('会话数', 'count'),
    { title: '占进入会话', dataIndex: 'rate', align: 'right', render: value => formatMetricValue(value, undefined, '%') },
    { title: '分步流失率', dataIndex: 'drop', align: 'right', render: value => formatMetricValue(value, undefined, '%') },
  ];
  return <div className="ix-stack" data-testid="insight-session-cohort">
    <div className="ix-report-grid">
      <Panel title="会话进展">
        <FunnelStageChart rows={rows} base={base} selectedStage={selectedStage} selectStage={setSelectedStage}
          label="会话转化漏斗" testId="insight-session-funnel" />
      </Panel>
      <StageRetentionChart rows={rows} base={base} selectedStage={selectedStage} selectStage={setSelectedStage}
        title="各环节转化留存率" periodLabel={periodLabel} />
    </div>
    {diagnostics && <Panel title={detailsTitle}>
      <Table {...dataTableProps(rows, 'key')} aria-label={detailsTitle}
        columns={localizeColumns(columns)} scroll={{ x: 390 }}
        rowClassName={row => row.key === selectedStage ? 'ix-funnel-row--selected' : ''} />
    </Panel>}
  </div>;
}

const replyStates = {
  NO_TURN: '尚无轮次', WAITING_USER: '等待用户补充', FAILED: '轮次失败', CANCELLED: '轮次取消',
  ACTIVE: '轮次进行中', COMPLETED_WITHOUT_REPLY: '轮次完成但无回复记录', UNRECORDED: '未记录',
};

export function InsightIncompleteReplies({ profile }) {
  if (!profile || !(profile.entered > 0)) return null;
  const { entered, sessions, intents, statuses, rounds } = profile;
  const shownIntents = (intents || []).slice(0, 5);
  const otherIntents = (intents || []).slice(5).reduce((sum, row) => sum + row.count, 0);
  const intentLabels = readableIntentLabels(shownIntents.map(row => row.key), otherIntents > 0,
    key => key === 'UNRECORDED' ? phrase('未记录') : phrase(toIntentLabel(key)));
  if (otherIntents) shownIntents.push({ key: null, count: otherIntents });
  const groups = [
    { title: '末轮意图', rows: shownIntents,
      label: key => key === null ? phrase('其他意图') : intentLabels.get(key) },
    { title: '末轮状态', rows: statuses, label: key => phrase(replyStates[key] || '未记录') },
    { title: '会话轮次', rows: [...(rounds || [])].sort((a, b) => a.key.localeCompare(b.key)),
      label: key => key === '3+' ? phrase('3 轮及以上') : phrase('{0} 轮', [key]) },
  ];
  return <Panel title="未完成回复的会话" testId="insight-incomplete-replies">
    <div className="ix-profile-summary">
      <strong>{formatMetricValue(sessions)}</strong><span>{phrase('个会话未出现已完成回复')}</span>
      <span className="ix-profile-summary__share">
        {phrase('占 {0} 个进入会话的 {1}', [formatMetricValue(entered), formatMetricValue(sessions / entered, undefined, '%')])}
      </span>
    </div>
    {sessions > 0 && <div className="ix-profile-grid">{groups.map(group => <section key={group.title} className="ix-profile-group">
      <h4>{phrase(group.title)}</h4>
      {group.rows.map(row => <div key={JSON.stringify(row.key)} className="ix-profile-row">
        <span title={group.label(row.key)}>{group.label(row.key)}</span>
        <progress max={sessions} value={row.count} aria-label={group.label(row.key)} />
        <strong>{formatMetricValue(row.count)}</strong>
      </div>)}
    </section>)}</div>}
  </Panel>;
}

const receiptLabels = {
  DEMO_QUERY_RESULT: '查询回执', DEMO_SIMULATION_RESULT: '模拟交易回执',
  DEMO_RECOMMENDATION_RESULT_V1: '理财推荐回执', DEMO_PRODUCT_EXPLANATION_RESULT_V1: '产品解读回执',
};

export function InsightDemoReceipts({ rows }) {
  const receipts = (rows || []).filter(row => Object.hasOwn(receiptLabels, row.key));
  if (!receipts.length) return null;
  const columns = [
    { title: '回执类型', dataIndex: 'key', render: key => phrase(receiptLabels[key]) }, numeric('已校验回执数', 'count'),
  ];
  return <Panel title="演示业务回执" testId="insight-demo-receipts">
    <Table {...dataTableProps(receipts, 'key')} columns={localizeColumns(columns)} />
  </Panel>;
}

function rankedLatencyRows(rows, group) {
  return (rows || []).filter(row => row[group] && Number.isFinite(row.latencyP95))
    .sort((a, b) => b.latencyP95 - a.latencyP95).slice(0, 8);
}

function LatencyBars({ rows, group }) {
  const names = rows.map(row => row[group].slice(row[group].indexOf('/') + 1));
  const labels = new Set(names).size === names.length ? names : rows.map(row => row[group]);
  const reversed = [...rows].reverse();
  const reversedLabels = [...labels].reverse();
  const height = Math.max(168, rows.length * 36 + 44);
  const option = {
    animation: false,
    grid: { left: 120, right: 92, top: 28, bottom: 26 },
    tooltip: {
      trigger: 'axis',
      axisPointer: { type: 'shadow' },
      renderMode: 'richText',
      formatter: ([item]) => {
        const row = reversed[item?.dataIndex];
        if (!row) return '';
        const samples = Number.isInteger(row.latencySampleCount)
          ? `\n${phrase('{0} 个时延样本', [formatMetricValue(row.latencySampleCount)])}`
          : '';
        return `${row[group]}\nP95 ${formatMetricValue(row.latencyP95, undefined, ' ms')}${samples}`;
      },
    },
    xAxis: {
      type: 'value',
      name: 'ms',
      nameGap: 6,
      axisLabel: { fontSize: 11, color: '#667085' },
      splitLine: { lineStyle: { color: '#e5edf4', type: 'dashed' } },
    },
    yAxis: {
      type: 'category',
      data: reversedLabels,
      axisTick: { show: false },
      axisLine: { lineStyle: { color: '#d0d5dd' } },
      axisLabel: { fontSize: 11, color: '#344054', width: 108, overflow: 'truncate' },
    },
    series: [{
      type: 'bar',
      barMaxWidth: 16,
      data: reversed.map((row) => ({
        value: Math.round(row.latencyP95),
        itemStyle: {
          color: '#1677ff',
          borderRadius: [0, 4, 4, 0],
        },
      })),
      label: {
        show: true,
        position: 'right',
        fontSize: 11,
        color: '#344054',
        formatter: ({ value }) => formatMetricValue(value, undefined, ' ms'),
      },
    }],
  };
  return <div className="ix-agent-ranking-chart">
    <EChart option={option} style={{ height }} notMerge />
    <ol className="ix-sr-only" style={{ position: 'absolute', width: 1, height: 1, overflow: 'hidden', clip: 'rect(0 0 0 0)', whiteSpace: 'nowrap' }}>
      {rows.map((row, index) => <li key={row[group]}>
        <span>{labels[index]}</span>
        <strong>{formatMetricValue(row.latencyP95, undefined, ' ms')}</strong>
        {Number.isInteger(row.latencySampleCount) && <small>
          {phrase('{0} 个时延样本', [formatMetricValue(row.latencySampleCount)])}
        </small>}
      </li>)}
    </ol>
  </div>;
}

export function InsightPerformanceRanking({ rows, dimension }) {
  const group = dimension === 'agent' ? 'agent' : 'model';
  const ranked = rankedLatencyRows(rows, group);
  if (ranked.length < 2) return null;
  const title = phrase(dimension === 'agent' ? 'Agent P95 耗时' : '模型 P95 耗时');
  return <section className="ix-perf-ranking" data-testid="insight-perf-ranking" aria-label={title}>
    <h3>{title} <small>{phrase('约 95% 的样本耗时在该值以内')}</small></h3>
    <LatencyBars rows={ranked} group={group} />
  </section>;
}

export function InsightAgentComparison({ rows }) {
  const observed = rankedLatencyRows(rows, 'agent');
  if (!observed.length) return null;
  const paired = rankedLatencyRows(rows.filter(row => Number.isFinite(row.errorRate)
    && row.latencySampleCount === row.calls), 'agent');
  const option = {
    color: palette,
    animation: false,
    grid: { left: 58, right: 32, top: 30, bottom: 40 },
    tooltip: { trigger: 'item', renderMode: 'richText' },
    xAxis: { type: 'value', name: 'ms', nameLocation: 'end', nameGap: 6 },
    yAxis: { type: 'value', name: '%', nameGap: 10, max: 100 },
    series: [{ type: 'scatter', symbolSize: 12, data: paired.map((row, index) => ({
      name: row.agent, value: [row.latencyP95, row.errorRate], itemStyle: { color: palette[index % palette.length] },
    })),
      markLine: {
        silent: true, symbol: 'none', label: { show: true, position: 'insideEndTop', formatter: ({ name }) => name, fontSize: 10 },
        lineStyle: { type: 'dashed', color: '#98a2b3' },
        data: [
          { name: phrase('错误率 1%'), yAxis: 1 },
        ],
      },
    }],
  };
  return <Panel title="Agent P95 耗时" testId="insight-agent-comparison">
    <LatencyBars rows={observed} group="agent" />
    {paired.length > 1 && <details className="ix-detail-disclosure">
      <summary>{phrase('Agent P95 耗时与错误率')} · {phrase('{0} 个 Agent', [paired.length])}</summary>
      <EChart option={option} style={{ height: 228 }} notMerge />
    </details>}
  </Panel>;
}
