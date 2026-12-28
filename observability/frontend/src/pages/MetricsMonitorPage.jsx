import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  metricDisplayName,
  metricUnitLabel,
  dimensionLabel,
  subDimensionLabel,
  metricTarget,
  metricSourceSheet,
  metricDefinition,
  metricResponsibilityDomain,
  metricDataSource,
} from '../i18n/metricPresentation';
import { useI18n } from '../i18n/I18nProvider';
import { phrase, localizeOptions } from '../i18n/phrases';
import Alert from 'antd/es/alert';
import Button from 'antd/es/button';
import Empty from 'antd/es/empty';
import Grid from 'antd/es/grid';
import Input from 'antd/es/input';
import Modal from 'antd/es/modal';
import Segmented from 'antd/es/segmented';
import Select from 'antd/es/select';
import Spin from 'antd/es/spin';
import Table from 'antd/es/table';
import { ClockCircleOutlined } from '@ant-design/icons';
import { ALL_AUTHORIZED, useSystemScope } from '../context/SystemScopeContext';
import ApiErrorAlert from '../components/ApiErrorAlert';
import MetricSourceUpdate from '../components/MetricSourceUpdate';
import CrossSystemCoverageBadge from '../components/metrics/CrossSystemCoverageBadge';
import MiniSpark, { sparkSymbol, sparkSymbolSize } from '../components/charts/MiniSpark';
import useECharts from '../hooks/useECharts';
import {
  buildDisplayPlan,
  applyMonitorHidden,
  dataBucketFor,
  formatChartNumber,
  formatDeltaSemantic,
  metricPresentation,
  thresholdStateLabel,
  metricEvidenceWindow,
  normalizeDisplayUnit,
  toMetricView,
} from './metric-monitor/metricMonitorModel';
import { FixedBatchPanel } from '../components/FixedBatchPanel';
import useMetricMonitorData from './metric-monitor/useMetricMonitorData';
import { readRangeSummary } from './metric-monitor/rangeSummary';
import { useDisplayConfig } from './display-config/DisplayConfigContext';
import { applyMonitorOrder } from './display-config/displayOrder';
import useMetricDisplayRange from '../hooks/useMetricDisplayRange';
import { sw } from '../utils/nav';

const { useBreakpoint } = Grid;

const DIMS = [
  { key: 'all', label: '全部' },
  { key: 'D1', label: 'D1 用户交互' },
  { key: 'D2', label: 'D2 运行性能' },
  { key: 'D3', label: 'D3 工具链' },
  { key: 'D4', label: 'D4 可靠性' },
  { key: 'D5', label: 'D5 模型知识质量' },
  { key: 'D6', label: 'D6 业务价值' },
  { key: 'D7', label: 'D7 安全观测' },
];

const SORT_OPTIONS = [
  { value: 'dim', label: '按二级维度分组' },
  { value: 'delta', label: '按变化幅度' },
  { value: 'state', label: '按状态' },
];

const VIEW_MODE_OPTIONS = [
  { value: 'production', label: '生产视图' },
  { value: 'full', label: '全量字典' },
];

const RANGE_LABEL = {
  '30m': '近 30m',
  '1h': '近 1h',
  '6h': '近 6h',
  '12h': '近 12h',
  '24h': '近 24h',
  '7d': '近 7d',
  '30d': '近 30d',
  '90d': '近 90d',
};

const DATA_BUCKETS = [
  { key: 'FRESH', label: '新鲜', color: '#1677ff', bg: '#e6f4ff', border: '#91caff' },
  { key: 'EMPTY', label: '无数据', color: '#ad6800', bg: '#fffbe6', border: '#ffe58f' },
  // ★ 0919 全景审核 PANO-6：「陈旧（有值但过期）」不再并进「无数据」（PANO-6 之模型侧同源修改）
  { key: 'STALE', label: '陈旧', color: '#874d00', bg: '#fff7e6', border: '#ffd591' },
  { key: 'UNAVAILABLE', label: '不可用', color: '#cf1322', bg: '#fff2f0', border: '#ffccc7' },
  { key: 'WAITING', label: '等待', color: '#ad4e00', bg: '#fff7e6', border: '#ffd591' },
];

const THRESHOLD_BUCKETS = [
  { key: 'OK', label: '正常', color: '#389e0d', bg: '#f6ffed', border: '#b7eb8f' },
  { key: 'WARN', label: '预警', color: '#d48806', bg: '#fffbe6', border: '#ffe58f' },
  { key: 'RISK', label: '异常', color: '#cf1322', bg: '#fff2f0', border: '#ffccc7' },
];

/**
 * 读取深链参数 `?metricId=`（P3）。
 *
 * ★ 用 `window.location.search` 而不是 `useSearchParams`：本页的既有单测在**无 Router**
 *   的环境下渲染它，而深链只在「进入本页」时需要读一次。
 * ★ 只认 `metricId`；空串按「没有深链」处理（`?metricId=` 不该打开任何东西）。
 */
function readDeepLinkMetricId() {
  if (typeof window === 'undefined' || !window.location || !window.location.search) {
    return null;
  }
  const value = new URLSearchParams(window.location.search).get('metricId');
  const trimmed = value == null ? '' : value.trim();
  return trimmed === '' ? null : trimmed;
}

function formatValue(value, digits = 2) {
  return formatChartNumber(value, digits);
}

function deltaSemantic(deltaPct, direction) {
  return formatDeltaSemantic(deltaPct, direction);
}

export function TrendChart({ points, color, digits = 2 }) {
  useI18n();
  const { chartRef, initChart, setOption } = useECharts();
  useEffect(() => {
    initChart();
    if (!points?.length) return;
    setOption({
      grid: { left: 42, right: 10, top: 12, bottom: 22 },
      tooltip: {
        trigger: 'axis',
        valueFormatter: (value) => formatChartNumber(value, digits),
      },
      xAxis: {
        type: 'category',
        data: points.map((point) => new Date(point.timestamp).toLocaleTimeString('zh-CN', { hour12: false })),
        axisLabel: { fontSize: 9 },
      },
      yAxis: {
        type: 'value',
        scale: digits !== 0,
        minInterval: digits === 0 ? 1 : undefined,
        axisLabel: {
          fontSize: 9,
          formatter: (value) => formatChartNumber(value, digits),
        },
      },
      series: [{
        type: 'line',
        data: points.map((point) => point.value),
        smooth: true,
        // A lone observation has no line segment; keep its actual marker visible.
        showSymbol: points.length === 1,
        symbol: sparkSymbol(points),
        symbolSize: sparkSymbolSize(points),
        itemStyle: { color },
        lineStyle: { width: 1.8, color },
        areaStyle: { opacity: 0.12, color },
      }],
    });
  }, [points, initChart, setOption, color, digits]);
  return <div ref={chartRef} style={{ width: '100%', height: 165 }} />;
}

function Spark({ points, color }) {
  useI18n();
  return points?.length
    ? <MiniSpark data={points.map((point) => point.value)} color={color} />
    : <div style={{ height: 36, display: 'grid', placeItems: 'center', color: 'rgba(0,0,0,.25)', fontSize: 11 }}>—</div>;
}

function MetricTile({ entry, view, onOpen, showSourceUpdate, systemDisplays, totalSystems }) {
  useI18n();
  const { current, deltaPct, points, presentation, direction, digits, unit, reduction } = view;
  const delta = deltaSemantic(deltaPct, direction);
  const hasValue = current !== null && current !== undefined && !Number.isNaN(current);
  const lowPriority = entry.implementationPriority === 'LOW';
  const borderTop = lowPriority && presentation.kind === 'fresh' ? '#d46b08' : presentation.bar;

  const activate = (target) => onOpen(entry, target);
  return (
    <div
      data-testid="metric-tile"
      role="button"
      tabIndex={0}
      aria-label={`${phrase('查看')} ${entry.metricId} ${metricDisplayName(entry)}`}
      onClick={(event) => activate(event.currentTarget)}
      onKeyDown={(event) => {
        if (event.key === 'Enter' || event.key === ' ') {
          event.preventDefault();
          activate(event.currentTarget);
        }
      }}
      style={{
        background: '#fff',
        border: '1px solid #f0f0f0',
        borderTop: `3px solid ${borderTop}`,
        borderRadius: 10,
        padding: '12px 14px 10px',
        cursor: 'pointer',
        minWidth: 0,
        overflow: 'hidden',
        boxShadow: '0 1px 2px rgba(0,0,0,.04)',
      }}
    >
      <div style={{ display: 'flex', alignItems: 'center', gap: 6, marginBottom: 6 }}>
        <span style={{ fontSize: 10, color: 'rgba(0,0,0,.45)', fontFamily: "'JetBrains Mono',monospace" }}>{entry.metricId}</span>
        <span style={{ fontSize: 10, padding: '1px 7px', borderRadius: 8, background: presentation.bg, color: presentation.text, fontWeight: 600, whiteSpace: 'nowrap' }}>
          {presentation.label}
        </span>
        {lowPriority && (
          <span style={{ marginLeft: 'auto', fontSize: 9, padding: '0 5px', borderRadius: 8, color: '#ad4e00', background: '#fff7e6' }}>{phrase('低优先级')}</span>
        )}
      </div>
      <div title={metricDisplayName(entry)} style={{ fontSize: 12, fontWeight: 600, color: 'rgba(0,0,0,.85)', marginBottom: 8, lineHeight: 1.35, whiteSpace: 'nowrap', overflow: 'hidden', textOverflow: 'ellipsis' }}>
        {metricDisplayName(entry)}
      </div>
      <div style={{ display: 'flex', alignItems: 'flex-end', gap: 6, marginBottom: 6, minWidth: 0 }}>
        <span data-testid="metric-value" style={{ fontSize: 22, fontWeight: 800, fontFamily: "'JetBrains Mono',monospace", color: hasValue ? 'rgba(0,0,0,.88)' : 'rgba(0,0,0,.25)', whiteSpace: 'nowrap' }}>
          {formatValue(current, digits)}
        </span>
        {unit && <span style={{ fontSize: 11, color: 'rgba(0,0,0,.45)', marginBottom: 3, whiteSpace: 'nowrap' }}>{unit}</span>}
        <span data-testid="metric-delta" style={{ fontSize: 11, fontFamily: "'JetBrains Mono',monospace", marginLeft: 'auto', marginBottom: 3, color: delta.color, whiteSpace: 'nowrap' }}>
          {delta.text}
        </span>
      </div>
      <div style={{ height: 32, marginBottom: 6 }}>
        <Spark points={points} color={presentation.bar} />
      </div>
      {reduction?.serverGoverned && (
        <div style={{ marginBottom: 6 }}>
          <CrossSystemCoverageBadge
            reduction={reduction}
            entry={entry}
            totalSystems={totalSystems}
            systemDisplays={systemDisplays}
            compact
          />
        </div>
      )}
      {showSourceUpdate && hasValue && <MetricSourceUpdate timestamp={view.result?.sourceUpdatedAt} />}
      <div style={{ display: 'flex', justifyContent: 'space-between', gap: 6, fontSize: 10, color: 'rgba(0,0,0,.45)' }}>
        <span title={metricTarget(entry) || ''} style={{ whiteSpace: 'nowrap', overflow: 'hidden', textOverflow: 'ellipsis' }}>{phrase('目标 ')}{metricTarget(entry) || phrase('待定')}</span>
        <span>{metricSourceSheet(entry) || ''}</span>
      </div>
    </div>
  );
}

function SetRow({ label, value, color }) {
  return (
    <div style={{ display: 'flex', justifyContent: 'space-between', gap: 10, borderBottom: '1px solid #f5f5f5', padding: '4px 2px' }}>
      <span style={{ color: 'rgba(0,0,0,.45)', flexShrink: 0 }}>{label}</span>
      <span style={{ color: color || 'rgba(0,0,0,.85)', fontWeight: 500, textAlign: 'right', overflowWrap: 'break-word', wordBreak: 'normal' }}>{value || '—'}</span>
    </div>
  );
}

function StatusAlert({ entry, view, onRetry }) {
  useI18n();
  const status = view.classification.dataState;
  if (status === 'WAITING_SOURCE' || status === 'WAITING_EXTERNAL' || status === 'WAITING_EVALUATION') {
    const dependency = status === 'WAITING_EVALUATION' ? phrase('评测系统') : metricDataSource(entry) || phrase('外部系统');
    return (
      <Alert
        type="warning"
        showIcon
        message={metricPresentation(view.classification).label}
        description={<span>{phrase('该指标依赖 ')}<b>{dependency}</b>{phrase('。数据到达前保持等待态，不显示 0 或推测值。')}</span>}
      />
    );
  }
  if (status === 'NOT_IMPLEMENTED') {
    return <Alert type="info" showIcon message={phrase('该指标尚未实现')} description={phrase('目录已保留稳定 ID，完成采集和存储后即可接入批量查询。')} />;
  }
  if (status === 'UNAVAILABLE' && view.result?.source === 'sql-cumulative-timer-baseline-missing') {
    return <Alert type="warning" showIcon message={phrase('累计指标基线不完整')} description={phrase('当前时间窗缺少可核对的累计起点，暂不展示不完整的次数或均值。')} />;
  }
  if (status === 'UNAVAILABLE') {
    return <Alert type="error" showIcon message={phrase('查询源不可用')} description={`${phrase('查询源：')}${view.result?.source || 'batch-api'}`} action={<Button size="small" onClick={onRetry}>{phrase('重试')}</Button>} />;
  }
  return <Alert type={status === 'STALE' ? 'warning' : 'info'} showIcon message={metricPresentation(view.classification).label} description={phrase('该时间窗没有可用于当前卡片的有效新鲜值。')} />;
}

export function RangeSummaryPanel({ result }) {
  const { locale } = useI18n();
  const summary = readRangeSummary(result?.rangeSummary, result?.rangeSummaryQuery);
  const messages = {
    NOT_PROVIDED: phrase('当前查询源未提供范围汇总'),
    NOT_ENABLED: phrase('范围汇总未启用'),
    UNSUPPORTED_VERSION: phrase('范围汇总版本不支持'),
    INVALID_EXTENSION: phrase('范围汇总校验失败'),
    UNAVAILABLE: phrase('范围汇总不可用'),
    NO_DATA: phrase('范围汇总没有已接收样本'),
  };
  const reasons = {
    SINGLE_SYSTEM_REQUIRED: phrase('请选择一个已授权系统'),
    UNIT_NOT_VERIFIED: phrase('单位来源未核验'),
    LEFT_BASELINE_MISSING: phrase('范围起点基线缺失'),
    UNKNOWN_PREFIX: phrase('来源起点未核验'),
    SOURCE_IDENTITY_MISSING: phrase('来源身份缺失'),
    SOURCE_CONFLICT: phrase('来源存在冲突'),
    INVALID_SOURCE_DATA: phrase('来源数据无效'),
    INVALID_RANGE: phrase('范围不适用'),
  };
  return <div data-testid="range-summary" style={{ border: '1px solid #f0f0f0', padding: '8px 12px', marginBottom: 10, borderRadius: 8, fontSize: 12 }}>
    <strong>{phrase('整范围可复算样本数')}</strong>
    {summary.state === 'AVAILABLE' ? <>
      <div>{phrase('样本均值')} {formatValue(summary.value, 1)} ms · {phrase('样本数')} {summary.count} · {phrase('时延合计')} {formatValue(summary.sum, 1)} ms</div>
      <div>{summary.dataStatus === 'STALE' ? phrase('陈旧样本，请勿作为当前健康结论') : phrase('已接收样本')} · {phrase('数据更新于')} {new Date(summary.sourceUpdatedAt).toLocaleString(locale, { hour12: false })}</div>
    </> : <div>{messages[summary.state]}{summary.state === 'UNAVAILABLE' && reasons[summary.reason] ? `${phrase('：')}${reasons[summary.reason]}` : ''}{summary.reason === 'ZERO_SAMPLES' ? phrase('（来源报告 0 次；均值不可计算）') : ''}</div>}
    <div style={{ color: 'rgba(0,0,0,.45)', marginTop: 4 }}>{phrase('仅汇总可完整归属的已接收 SDK 采样区间，不代表尚未上报调用或业务质量。样本均值不满足目录分位数定义。')}</div>
  </div>;
}

function DetailModalScopeControl() {
  useI18n();
  const scope = useSystemScope();
  const selectableKeys = Array.isArray(scope.rollupSystemKeys)
    ? scope.rollupSystemKeys
    : (scope.readableSystemKeys || []);
  if (scope.isLegacy || selectableKeys.length === 0) {
    return null;
  }
  const disabled = scope.mode === 'loading' || scope.mode === 'none';
  const value = scope.mode === 'single'
    ? scope.selectedSystemKey
    : scope.mode === 'all' ? ALL_AUTHORIZED : undefined;
  const displays = scope.systemDisplays || {};
  const options = [
    { value: ALL_AUTHORIZED, label: phrase('全部授权系统') },
    ...selectableKeys.map((key) => ({ value: key, label: displays[key] || key })),
  ];
  return (
    <span style={{ display: 'inline-flex', alignItems: 'center', gap: 6, fontWeight: 400, fontSize: 12 }}>
      <span style={{ color: 'rgba(0,0,0,.45)' }}>{phrase('系统范围')}</span>
      <Select
        aria-label={phrase('系统范围')}
        data-testid="detail-modal-system-scope-select"
        size="small"
        value={value}
        disabled={disabled}
        options={options}
        onChange={(key) => scope.selectSystem(key)}
        style={{ width: 170 }}
        popupMatchSelectWidth={false}
      />
    </span>
  );
}

function BusinessDomainSeries({ points, digits, unit, locale }) {
  const latest = new Map();
  for (const point of points || []) {
    const domain = point.tags?.business_type;
    const time = Date.parse(point.timestamp);
    if (!domain || !Number.isFinite(time) || !Number.isFinite(point.value)) continue;
    const tags = Object.entries(point.tags).sort(([a], [b]) => a.localeCompare(b));
    const key = JSON.stringify(tags);
    if (!latest.has(key) || time > latest.get(key).time) latest.set(key, { ...point, key, time, domain, tags });
  }
  if (!latest.size) return null;
  const rows = [...latest.values()].sort((a, b) => a.domain.localeCompare(b.domain));
  return (
    <Table
      style={{ marginBottom: 10 }}
      data-testid="metric-business-domain-series"
      size="small"
      pagination={rows.length > 8 ? { pageSize: 8, hideOnSinglePage: true } : false}
      dataSource={rows}
      columns={[
        { title: phrase('业务域'), dataIndex: 'domain', render: (domain, row) => (
          <span title={row.tags.map(([tag, value]) => tag + '=' + value).join(' · ')}>{domain}</span>
        ) },
        { title: phrase('最近数据点'), dataIndex: 'time', render: (time) => new Date(time).toLocaleString(locale, { hour12: false }) },
        { title: phrase('值'), dataIndex: 'value', align: 'right', render: (value) => [formatValue(value, digits), unit].filter(Boolean).join(' ') },
        { title: 'P95', dataIndex: 'p95', align: 'right', render: (value) => Number.isFinite(value)
          ? [formatValue(value, digits), unit].filter(Boolean).join(' ') : '—' },
      ]}
    />
  );
}

export function DetailModalBody({ entry, view, range, onRetry, systemDisplays = {}, totalSystems = null }) {
  const { locale } = useI18n();
  const { result, reduction, current, valueLabel, deltaPct, points, presentation, direction, digits, unit, classification,
    requiresSystemSelection, requiresDimensionSelection, seriesCount } = view;
  const isRun005 = entry.metricId === 'RUN-005';
  const latestBucket = points.length > 0 ? points[points.length - 1] : null;
  const hasReceivedBucket = ['FRESH', 'STALE'].includes(classification.dataState)
    && latestBucket && Number.isFinite(latestBucket.value)
    && Number.isFinite(Date.parse(latestBucket.timestamp));
  // The range reducer is not a five-minute bucket, even when rangeSummary is disabled.
  const headlineValue = isRun005 ? (hasReceivedBucket ? latestBucket.value : null) : current;
  const delta = deltaSemantic(deltaPct, direction);
  const freshness = result?.freshnessSeconds >= 0 ? `${result.freshnessSeconds}s` : '—';
  const updated = result?.sourceUpdatedAt ? new Date(result.sourceUpdatedAt).toLocaleString(locale, { hour12: false }) : '—';
  const dimLabel = locale === 'en-US' ? `${entry.dimension} ${dimensionLabel(entry.dimension)}` : (DIMS.find((item) => item.key === entry.dimension)?.label || entry.dimension);
  const thresholdLabel = thresholdStateLabel(classification, entry);
  return (
    <div data-testid="detail-modal-body">
      {entry.metricId === 'RUN-005' && <RangeSummaryPanel result={result} />}
      <div style={{ display: 'flex', gap: 10, marginBottom: 10, flexWrap: 'wrap' }}>
        <div style={{ flex: '1 1 180px', textAlign: 'center', padding: '8px 12px', background: '#f0f5ff', borderRadius: 8 }}>
          {/* PANO-2：标签随聚合口径变化（窗口合计/均值/峰值…），不再一律叫「当前值」 */}
          <div style={{ fontSize: 11, color: 'rgba(0,0,0,.45)' }}>{isRun005 ? phrase('最近已接收5分钟桶均值') : valueLabel}</div>
          <div style={{ fontSize: 22, fontWeight: 800, lineHeight: 1.25, fontFamily: "'JetBrains Mono',monospace" }}>{formatValue(headlineValue, digits)} <span style={{ fontSize: 12, color: 'rgba(0,0,0,.45)' }}>{unit}</span></div>
          {isRun005 && <div style={{ fontSize: 11, color: 'rgba(0,0,0,.45)' }}>{hasReceivedBucket
            ? `${phrase('桶时间：')}${new Date(latestBucket.timestamp).toLocaleString(locale, { hour12: false })}`
            : phrase('桶时间缺数')}</div>}
        </div>
        <div style={{ flex: '1 1 180px', textAlign: 'center', padding: '8px 12px', background: '#f6ffed', borderRadius: 8 }}>
          {/* PANO-1：口径已改为末桶 vs 首个非零桶（窗内趋势），不是跨窗环比 */}
          <div style={{ fontSize: 11, color: 'rgba(0,0,0,.45)' }} title={phrase('本窗口内末桶相对首个非零桶的变化，不是与上一周期比较')}>{phrase('窗内趋势')}</div>
          <div style={{ fontSize: 22, fontWeight: 800, lineHeight: 1.25, color: delta.color }}>{delta.text}</div>
        </div>
        <div style={{ flex: '1 1 180px', textAlign: 'center', padding: '8px 12px', background: presentation.bg, borderRadius: 8 }}>
          <div style={{ fontSize: 11, color: 'rgba(0,0,0,.45)' }}>{phrase('数据状态 / 阈值')}</div>
          <div style={{ fontSize: 20, fontWeight: 800, lineHeight: 1.25, color: presentation.text }}>{presentation.label}</div>
          <div style={{ fontSize: 10, color: 'rgba(0,0,0,.45)' }}>{thresholdLabel}</div>
        </div>
      </div>

      {reduction?.serverGoverned && (
        <div style={{ marginBottom: 10 }}>
          <CrossSystemCoverageBadge
            reduction={reduction}
            entry={entry}
            totalSystems={totalSystems}
            systemDisplays={systemDisplays}
            defaultExpanded={reduction.coverage === 'SPLIT_ONLY' || reduction.coverage === 'PARTIAL'}
          />
        </div>
      )}

      <div style={{ border: '1px solid #f0f0f0', borderRadius: 8, padding: '0 12px 8px', marginBottom: 10 }}>
        <div style={{ display: 'flex', justifyContent: 'space-between', padding: '6px 0', borderBottom: '1px solid #f5f5f5', marginBottom: 6, fontSize: 13 }}>
          <strong>{range.key ? phrase('近 {0} 趋势', [range.key]) : range.label}</strong>
          <span style={{ fontSize: 11, color: 'rgba(0,0,0,.45)' }}>{result?.source || '—'}{phrase(' · 新鲜度 ')}{freshness}</span>
        </div>
        {classification.dataState === 'STALE' && <Alert style={{ marginBottom: 8 }} type="warning" showIcon message={phrase('以下为陈旧数据，请勿作为当前健康结论')} />}
        {requiresSystemSelection ? (
          <Alert type="info" showIcon message={phrase('请选择一个已授权系统')} />
        ) : requiresDimensionSelection ? (
          <Alert type="info" showIcon message={phrase('存在 {0} 个业务维度序列', [seriesCount])} description={phrase('这些序列缺少可安全合并的分子/分母或聚合权重，因此页面不会任选一个值冒充总体值。请按目录允许标签查询后再比较。')} />
        ) : points.length > 0 ? <TrendChart points={points} color={presentation.bar} digits={digits} /> : <StatusAlert entry={entry} view={view} onRetry={onRetry} />}
      </div>

      {!requiresSystemSelection && ['FRESH', 'STALE'].includes(classification.dataState) && (
        <BusinessDomainSeries points={result?.points} digits={digits} unit={unit} locale={locale} />
      )}

      <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit,minmax(260px,1fr))', gap: '0 20px', fontSize: 11.5 }}>
        <SetRow label={phrase('一级维度')} value={dimLabel} />
        <SetRow label={phrase('二级维度')} value={subDimensionLabel(entry.subDimension)} />
        <SetRow label={phrase('数据状态')} value={classification.dataState} color={presentation.text} />
        <SetRow label={phrase('阈值状态')} value={thresholdLabel} />
        <SetRow label={phrase('数据源')} value={result?.source || metricDataSource(entry)} />
        <SetRow label={phrase('数据更新于')} value={updated} />
        <SetRow label={phrase('规范单位')} value={metricUnitLabel(entry.unit)} />
        <SetRow label={phrase('展示单位')} value={normalizeDisplayUnit(entry.displayUnit)} />
        <SetRow label={phrase('指标类型')} value={entry.semanticType} />
        <SetRow label={phrase('聚合方式')} value={entry.aggregation} />
        <SetRow label={phrase('目录状态')} value={entry.status} />
        <SetRow label={phrase('责任域')} value={metricResponsibilityDomain(entry)} />
      </div>
      <div style={{ fontSize: 11.5, color: 'rgba(0,0,0,.65)', background: '#fafafa', borderRadius: 6, padding: '6px 10px', marginTop: 8, lineHeight: 1.45 }}>
        {metricDefinition(entry) || '—'}
      </div>
    </div>
  );
}

function FilterChip({ item, count, active, testId, onClick }) {
  useI18n();
  return (
    <span
      role="button"
      tabIndex={0}
      data-testid={testId}
      onClick={onClick}
      onKeyDown={(event) => {
        if (event.key === 'Enter' || event.key === ' ') {
          event.preventDefault();
          onClick();
        }
      }}
      style={{
        padding: '3px 10px',
        borderRadius: 14,
        fontSize: 12,
        fontWeight: 600,
        cursor: 'pointer',
        border: `1px solid ${item.border}`,
        background: active ? item.border : item.bg,
        color: item.color,
      }}
    >
      {phrase(item.label)} {count}
    </span>
  );
}

export default function MetricsMonitorPage() {
  const { locale } = useI18n();
  const rangeKey = useMetricDisplayRange();
  const [dim, setDim] = useState('all');
  const [secDims, setSecDims] = useState([]);
  const [sortBy, setSortBy] = useState('dim');
  const [search, setSearch] = useState('');
  const [statusFilter, setStatusFilter] = useState(null);
  const [viewMode, setViewMode] = useState('production');
  const [governanceOpen, setGovernanceOpen] = useState(false);
  const [detailEntry, setDetailEntry] = useState(null);
  const lastTriggerRef = useRef(null);
  // ★ 深链入口（P3）：`/catalog?metricId=RUN-001` 必须真的落到那个指标上。
  //   读取 `window.location.search` 而不用 `useSearchParams`：本页允许在**无 Router** 的
  //   环境下渲染（既有单测就是这样），而深链参数只在「进入本页时」需要读一次。
  const [deepLinkId, setDeepLinkId] = useState(() => readDeepLinkMetricId());
  const [fixedWindow, setFixedWindow] = useState(() => {
    if (!deepLinkId) return null;
    const params = new URLSearchParams(window.location.search);
    return metricEvidenceWindow({
      from: params.get('evidenceFrom'),
      to: params.get('evidenceTo'),
      step: params.get('evidenceStep'),
    });
  });
  const returnToGlobalWindow = () => {
    setFixedWindow(null);
    setDeepLinkId(null);
    setSearch((prev) => (prev === deepLinkId ? '' : prev));
    sw('/catalog', { replace: true });
  };
  const [deepLinkMissing, setDeepLinkMissing] = useState(null);
  const handledDeepLinkRef = useRef(null);

  const demoWindow = !fixedWindow && ['7d', '30d', '90d'].includes(rangeKey);
  const scope = useSystemScope();
  const systemDisplays = scope?.systemDisplays || {};
  const totalSystems = scope?.mode === 'single'
    ? 1
    : scope?.mode === 'subset' && Array.isArray(scope?.selectedSystemKeys)
      ? scope.selectedSystemKeys.length
      : Array.isArray(scope?.rollupSystemKeys) && scope.rollupSystemKeys.length > 0
        ? scope.rollupSystemKeys.length
        : null;

  const {
    catalogVersion,
    metrics: catalog,
    results,
    loading,
    error,
    lastRefresh,
    refresh,
  } = useMetricMonitorData(rangeKey, fixedWindow);
  const { config: displayConfig } = useDisplayConfig();

  const views = useMemo(() => Object.fromEntries(
    catalog.map((entry) => [entry.metricId, toMetricView(entry, results[entry.metricId])]),
  ), [catalog, results]);

  const displayPlan = useMemo(
    () => applyMonitorHidden(buildDisplayPlan(catalog, viewMode), displayConfig?.monitor?.hiddenMetricIds),
    [catalog, viewMode, displayConfig],
  );

  const dataCounts = useMemo(() => {
    const counts = { FRESH: 0, EMPTY: 0, STALE: 0, UNAVAILABLE: 0, WAITING: 0 };
    catalog.forEach((entry) => {
      counts[dataBucketFor(views[entry.metricId].classification.dataState)] += 1;
    });
    return counts;
  }, [catalog, views]);

  const thresholdCounts = useMemo(() => {
    const counts = { OK: 0, WARN: 0, RISK: 0 };
    catalog.forEach((entry) => {
      const classification = views[entry.metricId].classification;
      if (classification.includeInHealth) counts[classification.thresholdState] += 1;
    });
    return counts;
  }, [catalog, views]);

  const matchesFilters = useCallback((entry) => {
    if (dim !== 'all' && entry.dimension !== dim) return false;
    if (secDims.length && !secDims.includes(entry.subDimension)) return false;
    const query = search.trim().toLowerCase();
    const haystack = `${entry.metricId} ${entry.displayName} ${metricDisplayName(entry)} ${entry.definition} ${metricDefinition(entry)} ${entry.dataSource}`.toLowerCase();
    if (query && !haystack.includes(query)) return false;
    if (statusFilter) {
      const classification = views[entry.metricId].classification;
      if (statusFilter.startsWith('data:') && dataBucketFor(classification.dataState) !== statusFilter.slice(5)) return false;
      if (statusFilter.startsWith('threshold:') && classification.thresholdState !== statusFilter.slice(10)) return false;
    }
    return true;
  }, [dim, secDims, search, statusFilter, views]);

  const sortEntries = useCallback((list) => {
    if (sortBy === 'dim') {
      return applyMonitorOrder(list, displayConfig?.monitor, catalog);
    }
    if (sortBy === 'delta') {
      const magnitude = ({ metricId }) => {
        const deltaPct = views[metricId].deltaPct;
        return Number.isFinite(deltaPct) ? Math.abs(deltaPct) : -1;
      };
      return [...list].sort((left, right) => magnitude(right) - magnitude(left));
    }
    const rank = { RISK: 0, WARN: 1, UNAVAILABLE: 2, WAITING: 3, EMPTY: 4, STALE: 5, OK: 6, FRESH: 7 };
    return [...list].sort((left, right) => {
      const leftView = views[left.metricId];
      const rightView = views[right.metricId];
      const leftState = leftView.classification.includeInHealth ? leftView.classification.thresholdState : dataBucketFor(leftView.classification.dataState);
      const rightState = rightView.classification.includeInHealth ? rightView.classification.thresholdState : dataBucketFor(rightView.classification.dataState);
      return (rank[leftState] ?? 9) - (rank[rightState] ?? 9);
    });
  }, [catalog, displayConfig?.monitor, sortBy, views]);

  const filtered = useMemo(
    () => sortEntries(displayPlan.visible.filter(matchesFilters)),
    [displayPlan, matchesFilters, sortEntries],
  );

  const governanceFiltered = useMemo(
    () => sortEntries(displayPlan.governanceDrawer.filter(matchesFilters)),
    [displayPlan, matchesFilters, sortEntries],
  );

  const hitCount = filtered.length + governanceFiltered.length;

  const subDimensionOptions = useMemo(() => dim === 'all' ? [] : [...new Set(
    applyMonitorOrder(
      catalog.filter((entry) => entry.dimension === dim),
      displayConfig?.monitor,
      catalog,
    ).map((entry) => entry.subDimension),
  )], [catalog, dim, displayConfig?.monitor]);

  const groupedByDim = useMemo(() => ['D1', 'D2', 'D3', 'D4', 'D5', 'D6', 'D7']
    .map((dimension) => ({
      dimension,
      label: DIMS.find((item) => item.key === dimension)?.label || dimension,
      items: filtered.filter((entry) => entry.dimension === dimension),
    }))
    .filter((group) => group.items.length), [filtered]);

  const openDetail = useCallback((entry, trigger) => {
    lastTriggerRef.current = trigger;
    setDetailEntry(entry);
  }, []);

  /**
   * 深链落地：`/catalog?metricId=RUN-001` ⇒ 打开该指标明细，并把 ID 填进搜索框
   * （关掉弹窗后仍能看到它，而不是回到 96 项全量里再找一遍）。
   *
   * ★ 只处理一次（`handledDeepLinkRef`）：否则每次目录刷新都会重新弹窗。
   * ★ 目标不在目录时**必须显式提示** —— 静默什么都不做，与「链接本来就是死的」
   *   在页面上的表现完全一样（I-56 的教训）。
   */
  useEffect(() => {
    if (!deepLinkId || loading || catalog.length === 0) return;
    const entry = catalog.find((item) => item.metricId === deepLinkId);
    if (!entry) {
      setDeepLinkMissing(deepLinkId);
      return;
    }
    setDeepLinkMissing(null);
    if (handledDeepLinkRef.current === deepLinkId) return;
    handledDeepLinkRef.current = deepLinkId;
    setSearch(deepLinkId);
    openDetail(entry, null);
  }, [deepLinkId, catalog, loading, openDetail]);

  const closeDetail = useCallback(() => {
    setDetailEntry(null);
    if (deepLinkId) {
      setSearch((prev) => (prev === deepLinkId ? '' : prev));
      setFixedWindow(null);
      setDeepLinkId(null);
      sw('/catalog', { replace: true });
    }
  }, [deepLinkId]);
  const returnFocus = useCallback(() => {
    lastTriggerRef.current?.focus?.();
    lastTriggerRef.current = null;
  }, []);

  const screens = useBreakpoint();
  const columns = (screens.xxl || screens.xl || screens.lg) ? 4 : screens.md ? 3 : screens.sm ? 2 : 1;
  const cardGrid = { display: 'grid', gridTemplateColumns: `repeat(${columns}, minmax(0, 1fr))`, gap: 10 };
  const range = fixedWindow
    ? { label: locale === 'en-US' ? 'Evidence window' : '洞察证据窗' }
    : { key: rangeKey, label: RANGE_LABEL[rangeKey] };
  const refreshTime = lastRefresh ? lastRefresh.toLocaleTimeString('zh-CN', { hour12: false }) : '—';
  const lowCount = catalog.filter((entry) => entry.implementationPriority === 'LOW').length;
  const detailView = detailEntry ? views[detailEntry.metricId] : null;

  return (
    <div data-testid="metrics-monitor-page" style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
      {/* ★ 深链结果必须显式交代（P3）：`/catalog?metricId=X` 的目标若不在当前目录，
          静默什么都不做，会与「链接本来就是死链」表现出完全一样的结果 ——
          那正是 `/metrics?metricId=…` 那条死链长期没被发现的原因（I-56）。 */}
      <FixedBatchPanel results={results} />
      {deepLinkMissing && (
        <Alert
          type="warning"
          showIcon
          data-testid="metric-deeplink-missing"
          message={`深链目标 ${deepLinkMissing} 不在当前目录或已被隐藏，未打开明细`}
          description="请到「指标字典」核对该 ID 是否存在；本提示不代表该指标没有数据。"
        />
      )}
      <div style={{ padding: '12px 16px', display: 'flex', alignItems: 'center', gap: 12, flexWrap: 'wrap', background: 'linear-gradient(90deg,#f0f7ff,#fff)', border: '1px solid #e6ebf0', borderRadius: 8 }}>
        <div style={{ display: 'flex', alignItems: 'center', gap: 8, fontWeight: 700, fontSize: 13 }}>
          <span style={{ width: 8, height: 8, borderRadius: '50%', background: error ? '#ff4d4f' : loading ? '#faad14' : '#52c41a' }} />
          {phrase('指标全景')}
          {fixedWindow ? (
            <span data-testid="metric-evidence-window" style={{ fontWeight: 400, fontSize: 12 }}>
              {locale === 'en-US' ? 'Evidence window' : '洞察证据窗'}{' '}
              <time dateTime={fixedWindow.from}>{fixedWindow.from.slice(0, 16).replace('T', ' ')}</time>
              {' – '}
              <time dateTime={fixedWindow.to}>{fixedWindow.to.slice(0, 16).replace('T', ' ')}</time>
              {' UTC '}
              <Button size="small" type="link" onClick={returnToGlobalWindow}>
                {locale === 'en-US' ? 'Use global window' : '切回全局周期'}
              </Button>
            </span>
          ) : (
            <span
              title={phrase('显示周期由页面右上角的时间范围控件统一控制（与总览大屏同一参数）')}
              style={{ fontWeight: 400, color: 'rgba(0,0,0,.45)', fontSize: 12 }}
            >
              V10 {catalogVersion || phrase('目录')}{phrase(' · 批量取数 · ')}{phrase(range.label)}{phrase('（右上角切换）')}
            </span>
          )}
        </div>

        <div style={{ display: 'flex', alignItems: 'center', gap: 5, flexWrap: 'wrap' }}>
          <span style={{ fontSize: 10, color: 'rgba(0,0,0,.45)' }}>{phrase('数据')}</span>
          {/* ★ 0919 全景审核 PANO-4（I-16 同族）：批量未落定时 results={} ⇒
              `catalogDataState` 会把约 90 项判成「不可用」，筹码在加载中就摆出吓人的红数。
              落定前不显示任何计数——「还没查」不能画成「查了都挂了」。 */}
          {!loading || Object.keys(results).length > 0 ? DATA_BUCKETS.map((item) => {
            const filter = `data:${item.key}`;
            return <FilterChip key={item.key} item={item} count={dataCounts[item.key]} active={statusFilter === filter} testId={`data-chip-${item.key}`} onClick={() => setStatusFilter(statusFilter === filter ? null : filter)} />;
          }) : <span data-testid="data-chips-pending" style={{ fontSize: 11, color: 'rgba(0,0,0,.45)' }}>{phrase('数据状态统计中…')}</span>}
        </div>
        <div style={{ display: 'flex', alignItems: 'center', gap: 5, flexWrap: 'wrap' }}>
          <span style={{ fontSize: 10, color: 'rgba(0,0,0,.45)' }}>{phrase('阈值')}</span>
          {THRESHOLD_BUCKETS.map((item) => {
            const filter = `threshold:${item.key}`;
            return <FilterChip key={item.key} item={item} count={thresholdCounts[item.key]} active={statusFilter === filter} testId={`threshold-chip-${item.key}`} onClick={() => setStatusFilter(statusFilter === filter ? null : filter)} />;
          })}
        </div>

        {/* 只保留数据新鲜度时间：刷新动作已由顶栏全局按钮 + 路由自动刷新承担，
            页内再放一个刷新按钮属重复入口，已移除（0915）。 */}
        <div style={{ flex: 1, minWidth: 150, display: 'flex', alignItems: 'center', gap: 6, fontSize: 11, color: 'rgba(0,0,0,.45)' }}>
          <ClockCircleOutlined />{phrase(' 刷新于 ')}{refreshTime}
        </div>
      </div>

      {error && <ApiErrorAlert error={error} onRetry={refresh} />}

      <Segmented value={dim} onChange={(value) => { setDim(value); setSecDims([]); }} options={DIMS.map((item) => ({ value: item.key, label: item.key === 'all' ? phrase(item.label) : locale === 'en-US' ? `${item.key} ${dimensionLabel(item.key)}` : item.label }))} style={{ overflowX: 'auto' }} />

      <div style={{ display: 'flex', alignItems: 'center', gap: 12, flexWrap: 'wrap' }}>
        <Segmented size="small" value={viewMode} onChange={setViewMode} options={localizeOptions(VIEW_MODE_OPTIONS)} />
        <Segmented size="small" value={sortBy} onChange={setSortBy} options={localizeOptions(SORT_OPTIONS)} />
        <Input.Search allowClear placeholder={phrase('搜索指标名称 / ID / 口径')} style={{ flex: 1, minWidth: 200, maxWidth: 360 }} onChange={(event) => setSearch(event.target.value)} />
        <span style={{ fontSize: 12, color: 'rgba(0,0,0,.45)' }}>
          {/* ★ 0919 全景审核 PANO-5（I-16 同族）：旧写法 `{catalog.length}/{catalog.length}` 是恒等式，
              batch 报错/在飞时都照样显示 96/96，把「没查完」冒充「全部查过」。分子改为**实际拿到结果数**。 */}
          {phrase('已查询 ')}<b data-testid="query-count">{Math.min(Object.keys(results).length, catalog.length)}/{catalog.length}</b>{phrase(' · 当前展示 ')}<b data-testid="display-count">{displayPlan.visible.length + displayPlan.governanceDrawer.length}</b>{phrase(' 项 · 命中 ')}<b data-testid="hit-count">{hitCount}</b>{phrase(' 个')}
        </span>
      </div>

      {dim !== 'all' && subDimensionOptions.length > 0 && (
        <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
          {subDimensionOptions.map((subDimension) => {
            const active = secDims.includes(subDimension);
            const toggle = () => setSecDims((previous) => active ? previous.filter((item) => item !== subDimension) : [...previous, subDimension]);
            return (
              <span key={subDimensionLabel(subDimension)} role="button" tabIndex={0} onClick={toggle} onKeyDown={(event) => { if (event.key === 'Enter' || event.key === ' ') { event.preventDefault(); toggle(); } }} style={{ padding: '3px 10px', borderRadius: 12, fontSize: 12, cursor: 'pointer', border: active ? '1px solid #1677ff' : '1px solid #d9d9d9', background: active ? '#e6f4ff' : '#fff', color: active ? '#1677ff' : 'rgba(0,0,0,.65)' }}>
                {subDimensionLabel(subDimension)}
              </span>
            );
          })}
        </div>
      )}

      <Spin spinning={loading}>
        {filtered.length === 0 ? (
          <Empty description={search ? phrase('没有命中指标，换一个关键词试试') : catalog.length ? phrase('该筛选条件暂无指标') : loading ? phrase('指标目录加载中…') : phrase('指标目录暂不可用')} style={{ padding: 40 }} />
        ) : sortBy === 'dim' ? (
          <div style={{ display: 'flex', flexDirection: 'column', gap: 16 }}>
            {groupedByDim.map((group) => {
              const tag = group.dimension === 'D1' ? { bg: '#e6f4ff', color: '#1677ff' }
                : group.dimension === 'D2' ? { bg: '#f9f0ff', color: '#722ed1' }
                  : group.dimension === 'D3' ? { bg: '#f6ffed', color: '#52c41a' }
                    : { bg: '#fff7e6', color: '#d48806' };
              const subGroups = Object.groupBy
                ? Object.groupBy(group.items, (entry) => entry.subDimension || phrase('未分类'))
                : group.items.reduce((accumulator, entry) => {
                  const key = entry.subDimension || phrase('未分类');
                  (accumulator[key] ||= []).push(entry);
                  return accumulator;
                }, {});
              return (
                <section key={group.dimension} style={{ background: '#fff', borderRadius: 8, boxShadow: '0 1px 2px rgba(0,0,0,.04)', padding: '16px 18px' }}>
                  <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', marginBottom: 4 }}>
                    <div style={{ display: 'flex', alignItems: 'center', gap: 8, fontSize: 15, fontWeight: 600 }}>
                      <span style={{ fontSize: 11, padding: '1px 6px', borderRadius: 3, background: tag.bg, color: tag.color }}>{group.dimension}</span>
                      {locale === 'en-US' ? dimensionLabel(group.dimension) : group.label}
                    </div>
                    <span style={{ fontSize: 12, color: 'rgba(0,0,0,.45)' }}>{group.items.length}{phrase(' 个指标 · ')}{Object.keys(subGroups).length}{phrase(' 个二级维度')}</span>
                  </div>
                  {Object.entries(subGroups).map(([subDimension, entries]) => (
                    <div key={subDimensionLabel(subDimension)}>
                      <div style={{ display: 'flex', alignItems: 'center', gap: 8, margin: '12px 0 10px', paddingLeft: 8, borderLeft: '3px solid #d9d9d9' }}>
                        <span style={{ fontSize: 12, fontWeight: 600, color: 'rgba(0,0,0,.65)' }}>{subDimensionLabel(subDimension)}</span>
                        <span style={{ fontSize: 11, color: 'rgba(0,0,0,.45)' }}>{entries.length}{phrase(' 个')}</span>
                      </div>
                      <div style={cardGrid}>
                        {entries.map((entry) => <MetricTile key={entry.metricId} entry={entry} view={views[entry.metricId]} onOpen={openDetail} showSourceUpdate={demoWindow} systemDisplays={systemDisplays} totalSystems={totalSystems} />)}
                      </div>
                    </div>
                  ))}
                </section>
              );
            })}
          </div>
        ) : (
          <div style={cardGrid}>
            {filtered.map((entry) => <MetricTile key={entry.metricId} entry={entry} view={views[entry.metricId]} onOpen={openDetail} showSourceUpdate={demoWindow} systemDisplays={systemDisplays} totalSystems={totalSystems} />)}
          </div>
        )}

        {governanceFiltered.length > 0 && (
          <section data-testid="governance-section" style={{ background: '#fff', borderRadius: 8, boxShadow: '0 1px 2px rgba(0,0,0,.04)', padding: '14px 18px', marginTop: 16 }}>
            <button
              type="button"
              data-testid="governance-toggle"
              aria-expanded={governanceOpen}
              onClick={() => setGovernanceOpen((open) => !open)}
              style={{
                display: 'flex', alignItems: 'center', gap: 8, width: '100%',
                background: 'transparent', border: 'none', padding: 0, cursor: 'pointer',
                fontSize: 14, fontWeight: 600, color: 'rgba(0,0,0,.85)', textAlign: 'left',
              }}
            >
              <span style={{ fontSize: 11, padding: '1px 6px', borderRadius: 3, background: '#fff0f6', color: '#c41d7f' }}>D7</span>
              {phrase('治理诊断')}
              <span style={{ fontSize: 12, fontWeight: 400, color: 'rgba(0,0,0,.45)' }}>{governanceFiltered.length}{phrase(' 项治理抽屉指标（')}{governanceOpen ? phrase('点击收起') : phrase('点击展开')}）</span>
            </button>
            {governanceOpen && (
              <div style={{ ...cardGrid, marginTop: 12 }}>
                {governanceFiltered.map((entry) => <MetricTile key={entry.metricId} entry={entry} view={views[entry.metricId]} onOpen={openDetail} showSourceUpdate={demoWindow} systemDisplays={systemDisplays} totalSystems={totalSystems} />)}
              </div>
            )}
          </section>
        )}
      </Spin>

      <Modal
        open={!!detailEntry}
        onCancel={closeDetail}
        afterClose={returnFocus}
        footer={null}
        centered
        width={980}
        styles={{ header: { marginBottom: 8 }, body: { maxHeight: 'calc(100vh - 108px)', overflowY: 'auto', paddingTop: 4 } }}
        title={detailEntry ? (
          <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: 12, paddingRight: 28, flexWrap: 'wrap' }}>
            <span>{`${detailEntry.metricId} · ${metricDisplayName(detailEntry)}`}</span>
            <DetailModalScopeControl />
          </div>
        ) : ''}
      >
        <Spin spinning={loading}>
          {detailEntry && detailView && <DetailModalBody entry={detailEntry} view={detailView} range={range} onRetry={refresh} systemDisplays={systemDisplays} totalSystems={totalSystems} />}
        </Spin>
      </Modal>

      <div style={{ fontSize: 11, color: 'rgba(0,0,0,.45)', padding: '4px 2px', lineHeight: 1.6 }}>
        {phrase('本页由 V10 指标目录和批量 governed query 驱动：始终查询全部 ')}<b>{catalog.length}</b>{phrase(' 个稳定 ID（含低优先级 ')}<b>{lowCount}</b>{phrase(' 个）；')}
        {viewMode === 'production'
          ? phrase('生产视图默认隐藏低优先级 6 项和 D7 派生隐藏项，治理抽屉 4 项收入“治理诊断”，可切换全量字典查看全部。')
          : phrase('全量字典视图按目录展示全部条目，包括低优先级与 D7 派生隐藏项。')}
        {phrase('数据状态与阈值健康独立统计；无数据、陈旧、等待或不可用指标均不计为“正常”，比率只按目录展示单位转换。')}
      </div>
    </div>
  );
}
