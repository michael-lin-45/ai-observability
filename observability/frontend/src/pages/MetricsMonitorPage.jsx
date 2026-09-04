import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import Alert from 'antd/es/alert';
import Button from 'antd/es/button';
import Empty from 'antd/es/empty';
import Grid from 'antd/es/grid';
import Input from 'antd/es/input';
import Modal from 'antd/es/modal';
import Segmented from 'antd/es/segmented';
import Spin from 'antd/es/spin';
import { ClockCircleOutlined, ReloadOutlined } from '@ant-design/icons';
import ApiErrorAlert from '../components/ApiErrorAlert';
import MiniSpark from '../components/charts/MiniSpark';
import useECharts from '../hooks/useECharts';
import {
  buildDisplayPlan,
  applyMonitorHidden,
  dataBucketFor,
  formatChartNumber,
  metricPresentation,
  toMetricView,
} from './metric-monitor/metricMonitorModel';
import useMetricMonitorData from './metric-monitor/useMetricMonitorData';
import { useDisplayConfig } from './display-config/DisplayConfigContext';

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

const TIME_RANGES = [
  { key: '1h', label: '近 1h' },
  { key: '6h', label: '近 6h' },
  { key: '24h', label: '近 24h' },
];

const DATA_BUCKETS = [
  { key: 'FRESH', label: '新鲜', color: '#1677ff', bg: '#e6f4ff', border: '#91caff' },
  { key: 'EMPTY', label: '无数据/陈旧', color: '#ad6800', bg: '#fffbe6', border: '#ffe58f' },
  { key: 'UNAVAILABLE', label: '不可用', color: '#cf1322', bg: '#fff2f0', border: '#ffccc7' },
  { key: 'WAITING', label: '等待', color: '#ad4e00', bg: '#fff7e6', border: '#ffd591' },
];

const THRESHOLD_BUCKETS = [
  { key: 'OK', label: '正常', color: '#389e0d', bg: '#f6ffed', border: '#b7eb8f' },
  { key: 'WARN', label: '预警', color: '#d48806', bg: '#fffbe6', border: '#ffe58f' },
  { key: 'RISK', label: '异常', color: '#cf1322', bg: '#fff2f0', border: '#ffccc7' },
];

function formatValue(value, digits = 2) {
  return formatChartNumber(value, digits);
}

function deltaSemantic(deltaPct, direction) {
  if (deltaPct === null || deltaPct === undefined || Number.isNaN(deltaPct)) {
    return { text: '无前值', color: 'rgba(0,0,0,.45)', good: null };
  }
  const arrow = deltaPct >= 0 ? '↑' : '↓';
  if (direction === 'watch') {
    return { text: `${arrow} ${Math.abs(deltaPct).toFixed(1)}%`, color: 'rgba(0,0,0,.45)', good: null };
  }
  const bad = direction === 'down' ? deltaPct > 0 : deltaPct < 0;
  return {
    text: `${arrow} ${Math.abs(deltaPct).toFixed(1)}%`,
    color: bad ? '#cf1322' : '#389e0d',
    good: !bad,
  };
}

function TrendChart({ points, color, digits = 2 }) {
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
        showSymbol: false,
        lineStyle: { width: 1.8, color },
        areaStyle: { opacity: 0.12, color },
      }],
    });
  }, [points, initChart, setOption, color, digits]);
  return <div ref={chartRef} style={{ width: '100%', height: 220 }} />;
}

function Spark({ points, color }) {
  return points?.length
    ? <MiniSpark data={points.map((point) => point.value)} color={color} />
    : <div style={{ height: 36, display: 'grid', placeItems: 'center', color: 'rgba(0,0,0,.25)', fontSize: 11 }}>—</div>;
}

function MetricTile({ entry, view, onOpen }) {
  const { current, deltaPct, points, presentation, direction, digits, unit } = view;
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
      aria-label={`查看 ${entry.metricId} ${entry.displayName}`}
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
          <span style={{ marginLeft: 'auto', fontSize: 9, padding: '0 5px', borderRadius: 8, color: '#ad4e00', background: '#fff7e6' }}>低优先级</span>
        )}
      </div>
      <div title={entry.displayName} style={{ fontSize: 12, fontWeight: 600, color: 'rgba(0,0,0,.85)', marginBottom: 8, lineHeight: 1.35, whiteSpace: 'nowrap', overflow: 'hidden', textOverflow: 'ellipsis' }}>
        {entry.displayName}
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
      <div style={{ display: 'flex', justifyContent: 'space-between', gap: 6, fontSize: 10, color: 'rgba(0,0,0,.45)' }}>
        <span title={entry.target || ''} style={{ whiteSpace: 'nowrap', overflow: 'hidden', textOverflow: 'ellipsis' }}>目标 {entry.target || '待定'}</span>
        <span>{entry.sourceSheet || ''}</span>
      </div>
    </div>
  );
}

function SetRow({ label, value, color }) {
  return (
    <div style={{ display: 'flex', justifyContent: 'space-between', gap: 12, borderBottom: '1px solid #f5f5f5', padding: '6px 2px' }}>
      <span style={{ color: 'rgba(0,0,0,.45)', flexShrink: 0 }}>{label}</span>
      <span style={{ color: color || 'rgba(0,0,0,.85)', fontWeight: 500, textAlign: 'right', wordBreak: 'break-all' }}>{value || '—'}</span>
    </div>
  );
}

function StatusAlert({ entry, view, onRetry }) {
  const status = view.classification.dataState;
  if (status === 'WAITING_SOURCE' || status === 'WAITING_EXTERNAL' || status === 'WAITING_EVALUATION') {
    const dependency = status === 'WAITING_EVALUATION' ? '评测系统' : entry.dataSource || '外部系统';
    return (
      <Alert
        type="warning"
        showIcon
        message={metricPresentation(view.classification).label}
        description={<span>该指标依赖 <b>{dependency}</b>。数据到达前保持等待态，不显示 0 或推测值。</span>}
      />
    );
  }
  if (status === 'NOT_IMPLEMENTED') {
    return <Alert type="info" showIcon message="该指标尚未实现" description="目录已保留稳定 ID，完成采集和存储后即可接入批量查询。" />;
  }
  if (status === 'UNAVAILABLE') {
    return <Alert type="error" showIcon message="查询源不可用" description={`查询源：${view.result?.source || 'batch-api'}`} action={<Button size="small" onClick={onRetry}>重试</Button>} />;
  }
  return <Alert type={status === 'STALE' ? 'warning' : 'info'} showIcon message={metricPresentation(view.classification).label} description="该时间窗没有可用于当前卡片的有效新鲜值。" />;
}

function DetailModalBody({ entry, view, range, onRetry }) {
  const { result, current, deltaPct, points, presentation, direction, digits, unit, classification, requiresDimensionSelection, seriesCount } = view;
  const delta = deltaSemantic(deltaPct, direction);
  const freshness = result?.freshnessSeconds >= 0 ? `${result.freshnessSeconds}s` : '—';
  const updated = result?.sourceUpdatedAt ? new Date(result.sourceUpdatedAt).toLocaleString('zh-CN', { hour12: false }) : '—';
  const dimLabel = DIMS.find((item) => item.key === entry.dimension)?.label || entry.dimension;
  return (
    <div data-testid="detail-modal-body">
      <div style={{ display: 'flex', gap: 16, marginBottom: 16, flexWrap: 'wrap' }}>
        <div style={{ flex: '1 1 180px', textAlign: 'center', padding: 14, background: '#f0f5ff', borderRadius: 8 }}>
          <div style={{ fontSize: 11, color: 'rgba(0,0,0,.45)' }}>当前值</div>
          <div style={{ fontSize: 28, fontWeight: 800, fontFamily: "'JetBrains Mono',monospace" }}>{formatValue(current, digits)} <span style={{ fontSize: 12, color: 'rgba(0,0,0,.45)' }}>{unit}</span></div>
        </div>
        <div style={{ flex: '1 1 180px', textAlign: 'center', padding: 14, background: '#f6ffed', borderRadius: 8 }}>
          <div style={{ fontSize: 11, color: 'rgba(0,0,0,.45)' }}>窗口变化</div>
          <div style={{ fontSize: 28, fontWeight: 800, color: delta.color }}>{delta.text}</div>
        </div>
        <div style={{ flex: '1 1 180px', textAlign: 'center', padding: 14, background: presentation.bg, borderRadius: 8 }}>
          <div style={{ fontSize: 11, color: 'rgba(0,0,0,.45)' }}>数据状态 / 阈值</div>
          <div style={{ fontSize: 25, fontWeight: 800, color: presentation.text }}>{presentation.label}</div>
          <div style={{ fontSize: 10, color: 'rgba(0,0,0,.45)' }}>{classification.thresholdState}</div>
        </div>
      </div>

      <div style={{ border: '1px solid #f0f0f0', borderRadius: 8, padding: '0 14px 12px', marginBottom: 16 }}>
        <div style={{ display: 'flex', justifyContent: 'space-between', padding: '10px 0', borderBottom: '1px solid #f5f5f5', marginBottom: 10 }}>
          <strong>近 {range.key} 趋势</strong>
          <span style={{ fontSize: 11, color: 'rgba(0,0,0,.45)' }}>{result?.source || '—'} · 新鲜度 {freshness}</span>
        </div>
        {classification.dataState === 'STALE' && <Alert style={{ marginBottom: 10 }} type="warning" showIcon message="以下为陈旧数据，请勿作为当前健康结论" />}
        {requiresDimensionSelection ? (
          <Alert type="info" showIcon message={`存在 ${seriesCount} 个业务维度序列`} description="这些序列缺少可安全合并的分子/分母或聚合权重，因此页面不会任选一个值冒充总体值。请按目录允许标签查询后再比较。" />
        ) : points.length > 0 ? <TrendChart points={points} color={presentation.bar} digits={digits} /> : <StatusAlert entry={entry} view={view} onRetry={onRetry} />}
      </div>

      <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit,minmax(240px,1fr))', gap: '0 24px', fontSize: 12 }}>
        <SetRow label="一级维度" value={dimLabel} />
        <SetRow label="二级维度" value={entry.subDimension} />
        <SetRow label="数据状态" value={classification.dataState} color={presentation.text} />
        <SetRow label="阈值状态" value={classification.thresholdState} />
        <SetRow label="数据源" value={result?.source || entry.dataSource} />
        <SetRow label="数据更新于" value={updated} />
        <SetRow label="规范单位" value={entry.unit} />
        <SetRow label="展示单位" value={entry.displayUnit} />
        <SetRow label="指标类型" value={entry.semanticType} />
        <SetRow label="聚合方式" value={entry.aggregation} />
        <SetRow label="目录状态" value={entry.status} />
        <SetRow label="责任域" value={entry.responsibilityDomain} />
      </div>
      <div style={{ fontSize: 12, color: 'rgba(0,0,0,.65)', background: '#fafafa', borderRadius: 6, padding: '8px 12px', marginTop: 12, lineHeight: 1.6 }}>
        {entry.definition || '—'}
      </div>
    </div>
  );
}

function FilterChip({ item, count, active, testId, onClick }) {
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
      {item.label} {count}
    </span>
  );
}

export default function MetricsMonitorPage() {
  const [dim, setDim] = useState('all');
  const [secDims, setSecDims] = useState([]);
  const [sortBy, setSortBy] = useState('dim');
  const [search, setSearch] = useState('');
  const [rangeKey, setRangeKey] = useState('6h');
  const [statusFilter, setStatusFilter] = useState(null);
  const [viewMode, setViewMode] = useState('production');
  const [governanceOpen, setGovernanceOpen] = useState(false);
  const [detailEntry, setDetailEntry] = useState(null);
  const lastTriggerRef = useRef(null);

  const {
    catalogVersion,
    metrics: catalog,
    results,
    loading,
    error,
    lastRefresh,
    refresh,
  } = useMetricMonitorData(rangeKey);
  const { config: displayConfig } = useDisplayConfig();

  const views = useMemo(() => Object.fromEntries(
    catalog.map((entry) => [entry.metricId, toMetricView(entry, results[entry.metricId])]),
  ), [catalog, results]);

  const displayPlan = useMemo(
    () => applyMonitorHidden(buildDisplayPlan(catalog, viewMode), displayConfig?.monitor?.hiddenMetricIds),
    [catalog, viewMode, displayConfig],
  );

  const dataCounts = useMemo(() => {
    const counts = { FRESH: 0, EMPTY: 0, UNAVAILABLE: 0, WAITING: 0 };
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
    const haystack = `${entry.metricId} ${entry.displayName} ${entry.definition} ${entry.dataSource}`.toLowerCase();
    if (query && !haystack.includes(query)) return false;
    if (statusFilter) {
      const classification = views[entry.metricId].classification;
      if (statusFilter.startsWith('data:') && dataBucketFor(classification.dataState) !== statusFilter.slice(5)) return false;
      if (statusFilter.startsWith('threshold:') && classification.thresholdState !== statusFilter.slice(10)) return false;
    }
    return true;
  }, [dim, secDims, search, statusFilter, views]);

  const sortEntries = useCallback((list) => {
    const dimensionRank = { D1: 0, D2: 1, D3: 2, D4: 3, D5: 4, D6: 5, D7: 6 };
    const priorityRank = { HIGH: 0, MEDIUM: 1, LOW: 2 };
    if (sortBy === 'dim') {
      return [...list].sort((left, right) =>
        (dimensionRank[left.dimension] ?? 9) - (dimensionRank[right.dimension] ?? 9)
        || (left.subDimension || '').localeCompare(right.subDimension || '', 'zh-CN')
        || (priorityRank[left.businessPriority] ?? 9) - (priorityRank[right.businessPriority] ?? 9));
    }
    if (sortBy === 'delta') {
      return [...list].sort((left, right) =>
        Math.abs(views[right.metricId].deltaPct ?? -Infinity) - Math.abs(views[left.metricId].deltaPct ?? -Infinity));
    }
    const rank = { RISK: 0, WARN: 1, UNAVAILABLE: 2, WAITING: 3, EMPTY: 4, OK: 5, FRESH: 6 };
    return [...list].sort((left, right) => {
      const leftView = views[left.metricId];
      const rightView = views[right.metricId];
      const leftState = leftView.classification.includeInHealth ? leftView.classification.thresholdState : dataBucketFor(leftView.classification.dataState);
      const rightState = rightView.classification.includeInHealth ? rightView.classification.thresholdState : dataBucketFor(rightView.classification.dataState);
      return (rank[leftState] ?? 9) - (rank[rightState] ?? 9);
    });
  }, [sortBy, views]);

  const filtered = useMemo(
    () => sortEntries(displayPlan.visible.filter(matchesFilters)),
    [displayPlan, matchesFilters, sortEntries],
  );

  const governanceFiltered = useMemo(
    () => displayPlan.governanceDrawer.filter(matchesFilters),
    [displayPlan, matchesFilters],
  );

  const hitCount = filtered.length + governanceFiltered.length;

  const subDimensionOptions = useMemo(() => dim === 'all' ? [] : [...new Set(
    catalog.filter((entry) => entry.dimension === dim).map((entry) => entry.subDimension),
  )].sort((left, right) => left.localeCompare(right, 'zh-CN')), [catalog, dim]);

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

  const closeDetail = useCallback(() => setDetailEntry(null), []);
  const returnFocus = useCallback(() => {
    lastTriggerRef.current?.focus?.();
    lastTriggerRef.current = null;
  }, []);

  const screens = useBreakpoint();
  const columns = (screens.xxl || screens.xl || screens.lg) ? 4 : screens.md ? 3 : screens.sm ? 2 : 1;
  const cardGrid = { display: 'grid', gridTemplateColumns: `repeat(${columns}, minmax(0, 1fr))`, gap: 10 };
  const range = TIME_RANGES.find((item) => item.key === rangeKey) || TIME_RANGES[1];
  const refreshTime = lastRefresh ? lastRefresh.toLocaleTimeString('zh-CN', { hour12: false }) : '—';
  const lowCount = catalog.filter((entry) => entry.implementationPriority === 'LOW').length;
  const detailView = detailEntry ? views[detailEntry.metricId] : null;

  return (
    <div data-testid="metrics-monitor-page" style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
      <div style={{ padding: '12px 16px', display: 'flex', alignItems: 'center', gap: 12, flexWrap: 'wrap', background: 'linear-gradient(90deg,#f0f7ff,#fff)', border: '1px solid #e6ebf0', borderRadius: 8 }}>
        <div style={{ display: 'flex', alignItems: 'center', gap: 8, fontWeight: 700, fontSize: 13 }}>
          <span style={{ width: 8, height: 8, borderRadius: '50%', background: error ? '#ff4d4f' : loading ? '#faad14' : '#52c41a' }} />
          指标实时监控
          <span style={{ fontWeight: 400, color: 'rgba(0,0,0,.45)', fontSize: 12 }}>V10 {catalogVersion || '目录'} · 批量取数 · {range.label}</span>
        </div>

        <div style={{ display: 'flex', alignItems: 'center', gap: 5, flexWrap: 'wrap' }}>
          <span style={{ fontSize: 10, color: 'rgba(0,0,0,.45)' }}>数据</span>
          {DATA_BUCKETS.map((item) => {
            const filter = `data:${item.key}`;
            return <FilterChip key={item.key} item={item} count={dataCounts[item.key]} active={statusFilter === filter} testId={`data-chip-${item.key}`} onClick={() => setStatusFilter(statusFilter === filter ? null : filter)} />;
          })}
        </div>
        <div style={{ display: 'flex', alignItems: 'center', gap: 5, flexWrap: 'wrap' }}>
          <span style={{ fontSize: 10, color: 'rgba(0,0,0,.45)' }}>阈值</span>
          {THRESHOLD_BUCKETS.map((item) => {
            const filter = `threshold:${item.key}`;
            return <FilterChip key={item.key} item={item} count={thresholdCounts[item.key]} active={statusFilter === filter} testId={`threshold-chip-${item.key}`} onClick={() => setStatusFilter(statusFilter === filter ? null : filter)} />;
          })}
        </div>

        <div style={{ flex: 1, minWidth: 150, display: 'flex', alignItems: 'center', gap: 6, fontSize: 11, color: 'rgba(0,0,0,.45)' }}>
          <ClockCircleOutlined /> 刷新于 {refreshTime}
          <Button size="small" type="text" aria-label="刷新指标" icon={<ReloadOutlined spin={loading} />} onClick={refresh} />
        </div>
        <Segmented size="small" value={rangeKey} onChange={setRangeKey} options={TIME_RANGES.map((item) => ({ value: item.key, label: item.label }))} />
      </div>

      {error && <ApiErrorAlert error={error} onRetry={refresh} />}

      <Segmented value={dim} onChange={(value) => { setDim(value); setSecDims([]); }} options={DIMS.map((item) => ({ value: item.key, label: item.label }))} style={{ overflowX: 'auto' }} />

      <div style={{ display: 'flex', alignItems: 'center', gap: 12, flexWrap: 'wrap' }}>
        <Segmented size="small" value={viewMode} onChange={setViewMode} options={VIEW_MODE_OPTIONS} />
        <Segmented size="small" value={sortBy} onChange={setSortBy} options={SORT_OPTIONS} />
        <Input.Search allowClear placeholder="搜索指标名称 / ID / 口径" style={{ flex: 1, minWidth: 200, maxWidth: 360 }} onChange={(event) => setSearch(event.target.value)} />
        <span style={{ fontSize: 12, color: 'rgba(0,0,0,.45)' }}>
          已查询 <b data-testid="query-count">{catalog.length}/{catalog.length}</b> · 当前展示 <b data-testid="display-count">{displayPlan.visible.length + displayPlan.governanceDrawer.length}</b> 项 · 命中 <b data-testid="hit-count">{hitCount}</b> 个
        </span>
      </div>

      {dim !== 'all' && subDimensionOptions.length > 0 && (
        <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
          {subDimensionOptions.map((subDimension) => {
            const active = secDims.includes(subDimension);
            const toggle = () => setSecDims((previous) => active ? previous.filter((item) => item !== subDimension) : [...previous, subDimension]);
            return (
              <span key={subDimension} role="button" tabIndex={0} onClick={toggle} onKeyDown={(event) => { if (event.key === 'Enter' || event.key === ' ') { event.preventDefault(); toggle(); } }} style={{ padding: '3px 10px', borderRadius: 12, fontSize: 12, cursor: 'pointer', border: active ? '1px solid #1677ff' : '1px solid #d9d9d9', background: active ? '#e6f4ff' : '#fff', color: active ? '#1677ff' : 'rgba(0,0,0,.65)' }}>
                {subDimension}
              </span>
            );
          })}
        </div>
      )}

      <Spin spinning={loading}>
        {filtered.length === 0 ? (
          <Empty description={search ? '没有命中指标，换一个关键词试试' : catalog.length ? '该筛选条件暂无指标' : '指标目录暂不可用'} style={{ padding: 40 }} />
        ) : sortBy === 'dim' ? (
          <div style={{ display: 'flex', flexDirection: 'column', gap: 16 }}>
            {groupedByDim.map((group) => {
              const tag = group.dimension === 'D1' ? { bg: '#e6f4ff', color: '#1677ff' }
                : group.dimension === 'D2' ? { bg: '#f9f0ff', color: '#722ed1' }
                  : group.dimension === 'D3' ? { bg: '#f6ffed', color: '#52c41a' }
                    : { bg: '#fff7e6', color: '#d48806' };
              const subGroups = Object.groupBy
                ? Object.groupBy(group.items, (entry) => entry.subDimension || '未分类')
                : group.items.reduce((accumulator, entry) => {
                  const key = entry.subDimension || '未分类';
                  (accumulator[key] ||= []).push(entry);
                  return accumulator;
                }, {});
              return (
                <section key={group.dimension} style={{ background: '#fff', borderRadius: 8, boxShadow: '0 1px 2px rgba(0,0,0,.04)', padding: '16px 18px' }}>
                  <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', marginBottom: 4 }}>
                    <div style={{ display: 'flex', alignItems: 'center', gap: 8, fontSize: 15, fontWeight: 600 }}>
                      <span style={{ fontSize: 11, padding: '1px 6px', borderRadius: 3, background: tag.bg, color: tag.color }}>{group.dimension}</span>
                      {group.label}
                    </div>
                    <span style={{ fontSize: 12, color: 'rgba(0,0,0,.45)' }}>{group.items.length} 个指标 · {Object.keys(subGroups).length} 个二级维度</span>
                  </div>
                  {Object.entries(subGroups).map(([subDimension, entries]) => (
                    <div key={subDimension}>
                      <div style={{ display: 'flex', alignItems: 'center', gap: 8, margin: '12px 0 10px', paddingLeft: 8, borderLeft: '3px solid #d9d9d9' }}>
                        <span style={{ fontSize: 12, fontWeight: 600, color: 'rgba(0,0,0,.65)' }}>{subDimension}</span>
                        <span style={{ fontSize: 11, color: 'rgba(0,0,0,.45)' }}>{entries.length} 个</span>
                      </div>
                      <div style={cardGrid}>
                        {entries.map((entry) => <MetricTile key={entry.metricId} entry={entry} view={views[entry.metricId]} onOpen={openDetail} />)}
                      </div>
                    </div>
                  ))}
                </section>
              );
            })}
          </div>
        ) : (
          <div style={cardGrid}>
            {filtered.map((entry) => <MetricTile key={entry.metricId} entry={entry} view={views[entry.metricId]} onOpen={openDetail} />)}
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
              治理诊断
              <span style={{ fontSize: 12, fontWeight: 400, color: 'rgba(0,0,0,.45)' }}>{governanceFiltered.length} 项治理抽屉指标（{governanceOpen ? '点击收起' : '点击展开'}）</span>
            </button>
            {governanceOpen && (
              <div style={{ ...cardGrid, marginTop: 12 }}>
                {governanceFiltered.map((entry) => <MetricTile key={entry.metricId} entry={entry} view={views[entry.metricId]} onOpen={openDetail} />)}
              </div>
            )}
          </section>
        )}
      </Spin>

      <Modal open={!!detailEntry} onCancel={closeDetail} afterClose={returnFocus} footer={null} width={900} title={detailEntry ? `${detailEntry.metricId} · ${detailEntry.displayName}` : ''}>
        {detailEntry && detailView && <DetailModalBody entry={detailEntry} view={detailView} range={range} onRetry={refresh} />}
      </Modal>

      <div style={{ fontSize: 11, color: 'rgba(0,0,0,.45)', padding: '4px 2px', lineHeight: 1.6 }}>
        本页由 V10 指标目录和批量 governed query 驱动：始终查询全部 <b>{catalog.length}</b> 个稳定 ID（含低优先级 <b>{lowCount}</b> 个）；
        {viewMode === 'production'
          ? '生产视图默认隐藏低优先级 6 项和 D7 派生隐藏项，治理抽屉 4 项收入“治理诊断”，可切换全量字典查看全部。'
          : '全量字典视图按目录展示全部条目，包括低优先级与 D7 派生隐藏项。'}
        数据状态与阈值健康独立统计；无数据、陈旧、等待或不可用指标均不计为“正常”，比率只按目录展示单位转换。
      </div>
    </div>
  );
}
