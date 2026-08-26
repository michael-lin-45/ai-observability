import React, { useEffect, useMemo, useState, useCallback } from 'react';
import { Segmented, Input, Modal, Empty, Alert, Spin, Tooltip, Tag, Button, Grid } from 'antd';
import { ReloadOutlined, ClockCircleOutlined } from '@ant-design/icons';
import {
  fetchMetricCatalog,
  fetchRealtimeMetrics,
  fetchGovernedMetric,
} from '../api/client';
import ApiErrorAlert from '../components/ApiErrorAlert';
import MiniSpark from '../components/charts/MiniSpark';
import useECharts from '../hooks/useECharts';

const { useBreakpoint } = Grid;

/**
 * MetricsMonitorPage — 指标实时监控（/catalog）
 *
 * 规格：《AI业务可观测落地设计规格-v1.1-指标实时监控页面规格-0826.md》§14.4
 * - 字典来自后端 GET /api/v1/metrics/catalog（默认 78 项 STANDARD）
 * - 当前值/环比：真实 API 尽力映射（realtime VO + governed query）；映射不到 → 诚实空态
 * - 数据诚实性：WAITING_* 显示「需外部输入/待评测」，绝不渲染为 0 或「正常」
 * - 接口整体失败时用确定性 mock 兜底并明确标注「模拟数据」
 * - 四象限涨跌语义：时延(dir=down)↑红↓绿；增长(dir=up)↑绿↓红；watch 灰
 * - V2 UI：顶部状态 chip（正常/预警/异常/低优先级）可点击筛选，按二级维度分组，卡片接近 DEMO
 */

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

const TIME_RANGES = [
  { key: '1h', label: '近 1h', ms: 3600_000 },
  { key: '6h', label: '近 6h', ms: 6 * 3600_000 },
  { key: '24h', label: '近 24h', ms: 24 * 3600_000 },
];

/** metric_id → realtime VO 字段映射（真实 API 尽力映射；未映射 → 诚实空态） */
const REALTIME_MAP = {
  'RUN-002': { field: 'avgLatency', unit: 'ms', dir: 'down', digits: 0 },
  'RUN-004': { field: 'ttftP95', unit: 'ms', dir: 'down', digits: 0 },
  'RUN-011': { field: 'tokenInput', unit: '', dir: 'watch', digits: 0 },
  'RUN-012': { field: 'tokenOutput', unit: '', dir: 'watch', digits: 0 },
  'AGT-001': { field: 'agentCallCount', unit: '次', dir: 'watch', digits: 0 },
  'USG-002': { field: 'requestCount', unit: '次', dir: 'watch', digits: 0 },
  'REL-005': { field: 'errorRate', unit: '%', dir: 'down', digits: 2, scale: 100 },
  'QLT-003': { field: 'intentAccuracy', unit: '%', dir: 'up', digits: 1, scale: 100, external: '待评测' },
  'BUS-001': { field: 'conversionRate', unit: '%', dir: 'up', digits: 1, scale: 100 },
};

/** 状态分类（用于顶部 chip 计数与筛选；和详情弹窗的 MetricDataStatus 解耦，聚合视图 vs 单点查询） */
const STATE_KINDS = [
  { key: 'ok', label: '正常', color: { bg: '#f6ffed', border: '#b7eb8f', text: '#389e0d', hover: '#eaffd9', active: '#d9f7be' } },
  { key: 'warn', label: '预警', color: { bg: '#fffbe6', border: '#ffe58f', text: '#d48806', hover: '#fff5cc', active: '#fff1b8' } },
  { key: 'risk', label: '异常', color: { bg: '#fff2f0', border: '#ffccc7', text: '#cf1322', hover: '#ffe2dd', active: '#ffd4cd' } },
];

function computeStateKind(entry, hasValue, deltaPct) {
  // 需外部数据源 / 评测系统 → 异常（需关注）
  if (entry.status === 'WAITING_EVALUATION' || entry.status === 'WAITING_EXTERNAL') return 'risk';
  if (entry.status === 'PROXY' || entry.status === 'ALIAS') return 'ok';
  if (!hasValue) return 'ok'; // AVAILABLE 但无实时值 → 待接入（kind=ok，由 statusLabelText 显示「待接入」）
  if (deltaPct == null || Number.isNaN(deltaPct)) return 'ok';
  const mag = Math.abs(deltaPct);
  if (mag > 10) return 'risk';
  if (mag > 5) return 'warn';
  return 'ok';
}

function seededValue(metricId, seed) {
  let h = 0;
  for (let i = 0; i < metricId.length; i += 1) h = (h * 31 + metricId.charCodeAt(i)) % 100000;
  const base = 40 + (h % 900);
  const wave = Math.sin((seed / 5) + h) * base * 0.15;
  return base + wave;
}

function formatValue(value, digits = 1) {
  if (value === null || value === undefined || Number.isNaN(value)) return '—';
  if (Math.abs(value) >= 1000000) return `${(value / 1000000).toFixed(2)}M`;
  if (Math.abs(value) >= 10000) return value.toLocaleString('zh-CN', { maximumFractionDigits: 0 });
  return Number(value).toFixed(digits);
}

/** 四象限环比：红=向坏 / 绿=向好 / 灰=中性；good=true 向好 / false 向坏 / null 仅观察 */
function deltaSemantic(deltaPct, dir) {
  if (deltaPct == null || Number.isNaN(deltaPct)) {
    return { text: '无前值', color: 'rgba(0,0,0,.45)', good: null };
  }
  const arrow = deltaPct >= 0 ? '↑' : '↓';
  if (dir === 'watch') {
    return { text: `${arrow} ${Math.abs(deltaPct).toFixed(1)}%`, color: 'rgba(0,0,0,.45)', good: null };
  }
  const bad = dir === 'down' ? deltaPct > 0 : deltaPct < 0;
  return {
    text: `${arrow} ${Math.abs(deltaPct).toFixed(1)}%`,
    color: bad ? '#cf1322' : '#389e0d',
    good: bad ? false : true,
  };
}

function stateLabel(kind) {
  return (STATE_KINDS.find((k) => k.key === kind) || {}).label || '—';
}

function stateColor(kind) {
  return (STATE_KINDS.find((k) => k.key === kind) || {}).color || STATE_KINDS[0].color;
}

/** 状态细分文案：WAITING_* 优先用业务语（待评测/需外部输入），无值显示「待接入」，否则用 kind label */
function statusLabelText(entry, kind, hasValue) {
  if (entry?.status === 'WAITING_EVALUATION') return '待评测';
  if (entry?.status === 'WAITING_EXTERNAL') return '需外部输入';
  if (entry?.status === 'PROXY') return '代理口径';
  if (entry?.status === 'ALIAS') return '别名';
  if (hasValue === false) return '待接入';
  return stateLabel(kind);
}

/** 顶部彩色条颜色（按 kind：绿/黄/红/橙的「low」已废弃，fallback 走 ok 绿） */
function barColor(kind) {
  if (kind === 'risk') return '#cf1322';
  if (kind === 'warn') return '#d48806';
  if (kind === 'low') return '#d46b08';
  return '#389e0d';
}

function TrendChart({ points, color }) {
  const { chartRef, initChart, setOption } = useECharts();
  useEffect(() => {
    initChart();
    if (!points || points.length === 0) return;
    const times = points.map((p) => new Date(p.timestamp).toLocaleTimeString('zh-CN', { hour12: false }));
    const values = points.map((p) => p.value);
    setOption({
      grid: { left: 36, right: 8, top: 6, bottom: 18 },
      tooltip: { trigger: 'axis' },
      xAxis: { type: 'category', data: times, axisLabel: { fontSize: 9 }, show: false },
      yAxis: { type: 'value', scale: true, axisLabel: { fontSize: 9 } },
      series: [{
        type: 'line',
        data: values,
        smooth: true,
        showSymbol: false,
        lineStyle: { width: 1.8, color },
        areaStyle: { opacity: 0.12, color },
      }],
    });
  }, [points, initChart, setOption, color]);
  return <div ref={chartRef} style={{ width: '100%', height: 36 }} />;
}

function Spark({ points, color }) {
  return points && points.length > 0
    ? <MiniSpark data={points.map((p) => p.value)} color={color} />
    : <div style={{ height: 36, display: 'flex', alignItems: 'center', justifyContent: 'center', color: 'rgba(0,0,0,.25)', fontSize: 11 }}>—</div>;
}

/**
 * MetricTile — 指标卡片（对齐 DEMO v25.4 catGrid 1477-1486 行样式）
 * 顶部 3px 彩色条 + header（metric_id + 状态胶囊 + 优先级徽章）+ 标题 + 大数值/单位/环比 + 趋势 + 底部"目标"
 * v25.4.2：去 ⚑对比组前缀 / subDimension / 采集行
 */
function MetricTile({ entry, current, deltaPct, sparkData, mockMode, onOpen }) {
  const dir = (REALTIME_MAP[entry.metricId] || {}).dir || 'watch';
  const ds = deltaSemantic(deltaPct, dir);
  const hasValue = current !== null && current !== undefined && !Number.isNaN(current);
  const kind = computeStateKind(entry, hasValue, deltaPct);
  const mapped = REALTIME_MAP[entry.metricId] || {};
  const value = hasValue ? formatValue(current, mapped.digits ?? 1) : '—';
  const unit = mapped.unit ?? '';
  const sC = stateColor(kind);
  return (
    <div
      data-testid="metric-tile"
      onClick={() => onOpen(entry)}
      role="button"
      tabIndex={0}
      onKeyDown={(e) => { if (e.key === 'Enter' || e.key === ' ') onOpen(entry); }}
      title={`点击查看 ${entry.displayName} 趋势详情`}
      style={{
        background: '#fff',
        border: '1px solid #f0f0f0',
        borderRadius: 10,
        padding: '12px 14px 10px',
        borderTop: `3px solid ${barColor(kind)}`,
        cursor: 'pointer',
        transition: '.15s',
        minWidth: 0,
        overflow: 'hidden',
      }}
      onMouseEnter={(e) => { e.currentTarget.style.boxShadow = '0 2px 10px rgba(22,119,255,.14)'; e.currentTarget.style.transform = 'translateY(-1px)'; }}
      onMouseLeave={(e) => { e.currentTarget.style.boxShadow = '0 1px 2px rgba(0,0,0,.04)'; e.currentTarget.style.transform = 'translateY(0)'; }}
    >
      {/* header：metric_id + 状态胶囊（去优先级徽章 / 保留状态胶囊） */}
      <div style={{ display: 'flex', alignItems: 'center', gap: 6, marginBottom: 6 }}>
        <span style={{ fontSize: 10, color: 'rgba(0,0,0,.45)', fontFamily: "'JetBrains Mono',monospace" }}>{entry.metricId}</span>
        <span style={{ fontSize: 10, padding: '1px 7px', borderRadius: 8, background: sC.bg, color: sC.text, fontWeight: 600, whiteSpace: 'nowrap' }}>
          {statusLabelText(entry, kind, hasValue)}
        </span>
        {mockMode && <Tag color="gold" style={{ marginLeft: 'auto', fontSize: 9, margin: 0, lineHeight: '14px', padding: '0 4px' }}>模拟</Tag>}
      </div>
      {/* 标题（单独一行） */}
      <div style={{ fontSize: 12, fontWeight: 600, color: 'rgba(0,0,0,.85)', marginBottom: 8, lineHeight: 1.35, whiteSpace: 'nowrap', overflow: 'hidden', textOverflow: 'ellipsis' }} title={entry.displayName}>
        {entry.displayName}
      </div>
      {/* 大数值 + 单位 + 环比 */}
      <div style={{ display: 'flex', alignItems: 'flex-end', gap: 6, marginBottom: 6, minWidth: 0 }}>
        <span data-testid="metric-value" style={{ fontSize: 22, fontWeight: 800, fontFamily: "'JetBrains Mono',monospace", color: hasValue ? 'rgba(0,0,0,.88)' : 'rgba(0,0,0,.25)', whiteSpace: 'nowrap' }}>
          {value}
        </span>
        {unit && <span style={{ fontSize: 11, color: 'rgba(0,0,0,.45)', marginBottom: 3, whiteSpace: 'nowrap' }}>{unit}</span>}
        <span data-testid="metric-delta" style={{ fontSize: 11, fontFamily: "'JetBrains Mono',monospace", marginLeft: 'auto', marginBottom: 3, color: ds.color, whiteSpace: 'nowrap' }}>
          {ds.text}
        </span>
      </div>
      {/* 趋势 */}
      <div style={{ height: 32, marginBottom: 6 }}>
        <Spark points={sparkData} color={kind === 'risk' ? '#cf1322' : kind === 'warn' ? '#d48806' : kind === 'low' ? '#d46b08' : '#1677ff'} />
      </div>
      {/* 底部目标 */}
      <div style={{ display: 'flex', justifyContent: 'space-between', fontSize: 10, color: 'rgba(0,0,0,.45)' }}>
        <span style={{ whiteSpace: 'nowrap', overflow: 'hidden', textOverflow: 'ellipsis' }}>目标 {(entry.target) || '-'}</span>
        <span />
      </div>
    </div>
  );
}

function SetRow({ k, v, color }) {
  return (
    <div style={{ display: 'flex', justifyContent: 'space-between', borderBottom: '1px solid #f5f5f5', padding: '6px 2px' }}>
      <span style={{ color: 'rgba(0,0,0,.45)', flexShrink: 0 }}>{k}</span>
      <span style={{ color: color || 'rgba(0,0,0,.85)', fontWeight: 500, textAlign: 'right', wordBreak: 'break-all' }}>{v}</span>
    </div>
  );
}

/** 无数据点时的诚实状态提示（按 MetricDataStatus 分情况，非固定文案） */
function StatusAlert({ status, entry, freshness, source, onRetry }) {
  if (status === 'WAITING_SOURCE' || entry.status === 'WAITING_EXTERNAL' || entry.status === 'WAITING_EVALUATION') {
    return (
      <Alert type="warning" showIcon
        message={`需${entry.status === 'WAITING_EVALUATION' ? '评测' : '外部'}数据源接入`}
        description={<span>该指标依赖 <b>{entry.dataSource}</b>（{entry.collection}），接入后自动展示趋势。按数据诚实性原则，<b>不展示伪造数值</b>。</span>} />
    );
  }
  if (status === 'NOT_IMPLEMENTED') {
    return <Alert type="info" showIcon message="该指标尚未实现" description="按数据诚实性原则，不展示伪造数值；实现后接入 governed 端点即可展示。" />;
  }
  if (status === 'STALE') {
    return <Alert type="warning" showIcon message={`数据已陈旧（${freshness} 未更新）`} description="查询源返回了数据点但已超过新鲜度阈值，可结合数据源状态判断是否切换或重试。" />;
  }
  if (status === 'UNAVAILABLE') {
    return <Alert type="error" showIcon message="查询源不可用" description={`查询源：${source || '—'}。可点击重试或检查查询源/Prometheus/SQL adapter 健康度。`} action={<Button size="small" onClick={onRetry}>重试</Button>} />;
  }
  return <Alert type="info" showIcon message="当前窗口暂无数据点" description="该指标已纳入目录，但当前时间窗内尚无数据点；可能数据源尚未上报、采集延迟，或时间窗选得过窄。" />;
}

/**
 * DetailModalBody — 详情弹窗主体（对齐 DEMO v25.4 catDetail 结构）
 * 顶部三块统计（当前值 / 环比变化 / 状态）+ 趋势区 + 信息网格 + 口径 note + 聚合约束 chips
 */
function DetailModalBody({ detail, range, onRetry }) {
  if (!detail) return null;
  const { entry, points, status, source, sourceUpdatedAt, freshnessSeconds, current, deltaPct, kind } = detail;
  const hasPoints = points && points.length > 0;
  const dir = (REALTIME_MAP[entry.metricId] || {}).dir || 'watch';
  const mapped = REALTIME_MAP[entry.metricId] || {};
  const hasValue = current !== null && current !== undefined && !Number.isNaN(current);
  const ds = deltaSemantic(deltaPct, dir);
  const sLabel = statusLabelText(entry, kind);
  const sColor = stateColor(kind).text;
  const valueText = hasValue ? formatValue(current, mapped.digits ?? 1) : '—';
  const unit = mapped.unit ?? '';
  const dimLabel = (DIMS.find((d) => d.key === entry.dimension) || {}).label || entry.dimension;
  const freshness = freshnessSeconds != null && freshnessSeconds >= 0 ? `${freshnessSeconds}s` : '—';
  const updated = sourceUpdatedAt ? new Date(sourceUpdatedAt).toLocaleTimeString('zh-CN', { hour12: false }) : '—';
  const prioText = entry.businessPriority === 'HIGH' ? '高' : entry.businessPriority === 'MEDIUM' ? '中' : entry.businessPriority === 'LOW' ? '低' : '—';

  return (
    <div data-testid="detail-modal-body">
      {/* 顶部三块统计（DEMO 一致） */}
      <div style={{ display: 'flex', gap: 16, marginBottom: 16 }}>
        <div style={{ flex: 1, textAlign: 'center', padding: 14, background: '#f0f5ff', borderRadius: 8 }}>
          <div style={{ fontSize: 11, color: 'rgba(0,0,0,.45)' }}>当前值</div>
          <div style={{ fontSize: 28, fontWeight: 800, fontFamily: "'JetBrains Mono',monospace", color: hasValue ? 'rgba(0,0,0,.88)' : 'rgba(0,0,0,.25)' }}>
            {valueText}{unit && <span style={{ fontSize: 12, color: 'rgba(0,0,0,.45)' }}> {unit}</span>}
          </div>
        </div>
        <div style={{ flex: 1, textAlign: 'center', padding: 14, background: ds.good === false ? '#fff7f7' : '#f6ffed', borderRadius: 8 }}>
          <div style={{ fontSize: 11, color: 'rgba(0,0,0,.45)' }}>环比变化</div>
          <div style={{ fontSize: 28, fontWeight: 800, fontFamily: "'JetBrains Mono',monospace", color: ds.color }}>{ds.text}</div>
          <div style={{ fontSize: 10, color: 'rgba(0,0,0,.45)', marginTop: 2 }}>{ds.good === true ? '向好' : ds.good === false ? '向坏' : '仅观察'}</div>
        </div>
        <div style={{ flex: 1, textAlign: 'center', padding: 14, background: '#faf5ff', borderRadius: 8 }}>
          <div style={{ fontSize: 11, color: 'rgba(0,0,0,.45)' }}>状态</div>
          <div style={{ fontSize: 28, fontWeight: 800, color: sColor }}>{sLabel}</div>
        </div>
      </div>

      {/* 趋势区：①有数据点→TrendChart ②无点但有当前值（realtime 快照）→ 占位+诚实说明 ③既无点也无值且 WAITING_*→StatusAlert */}
      <div style={{ border: '1px solid #f0f0f0', borderRadius: 8, padding: '0 14px 12px', marginBottom: 16 }}>
        <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', padding: '10px 0', borderBottom: '1px solid #f5f5f5', marginBottom: 10 }}>
          <div style={{ fontSize: 13, fontWeight: 600, color: 'rgba(0,0,0,.85)' }}>近 {range.key} 趋势</div>
          <span style={{ fontSize: 11, color: 'rgba(0,0,0,.45)' }}>{unit}{unit ? ' · ' : ''}目标 {(entry.target) || '-'}</span>
        </div>
        {hasPoints ? (
          <TrendChart points={points} color={kind === 'risk' ? '#ff4d4f' : '#1677ff'} />
        ) : hasValue ? (
          <Alert
            type="info"
            showIcon
            message={`当前快照值 ${valueText}${unit ? ' ' + unit : ''}`}
            description="时间序列未接入（governed query 无 points），仅展示来自实时聚合的当前值快照；如需趋势图，待该指标时间序列数据源接入后可自动展示。"
          />
        ) : (
          <div style={{ padding: '6px 0 2px' }}>
            <StatusAlert status={status} entry={entry} freshness={freshness} source={source} onRetry={onRetry} />
          </div>
        )}
      </div>

      {/* 信息网格（DEMO set-row 2 列） */}
      <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: '0 24px', fontSize: 12, marginTop: 4 }}>
        <SetRow k="一级维度" v={dimLabel} />
        <SetRow k="二级维度" v={entry.subDimension} />
        <SetRow k="指标类型" v={entry.semanticType} />
        <SetRow k="聚合方式" v={entry.aggregation || '—'} />
        <SetRow k="业务优先级" v={prioText} color={entry.businessPriority === 'HIGH' ? '#cf1322' : entry.businessPriority === 'MEDIUM' ? '#d48806' : undefined} />
        <SetRow k="字典状态" v={sLabel} color={sColor} />
        <SetRow k="数据状态" v={status || '—'} />
        <SetRow k="数据更新于" v={updated} />
      </div>

      {/* 口径 note（DEMO 一致） */}
      <div style={{ fontSize: 12, color: 'rgba(0,0,0,.65)', background: '#fafafa', borderRadius: 6, padding: '8px 12px', marginTop: 12, lineHeight: 1.6 }}>
        {entry.definition}
      </div>

      {/* 聚合约束 / 不合并原因 chips（DEMO 一致，fallback 文案） */}
      <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap', marginTop: 10 }}>
        <span style={{ fontSize: 10, padding: '2px 8px', borderRadius: 10, background: '#e6f4ff', color: '#1677ff', border: '1px solid #91caff', fontWeight: 600 }}>
          ⚖ 聚合约束：{entry.groupRule || '口径可比才并列'}
        </span>
        <span style={{ fontSize: 10, padding: '2px 8px', borderRadius: 10, background: '#fffbe6', color: '#ad6800', border: '1px solid #ffe58f' }}>
          ⓘ 不合并原因：{entry.groupNoMerge || '—'}
        </span>
      </div>
    </div>
  );
}

export default function MetricsMonitorPage() {
  const [catalog, setCatalog] = useState([]);
  const [realtime, setRealtime] = useState(null);
  const [series, setSeries] = useState({});
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);
  const [mockMode, setMockMode] = useState(false);
  const [seed, setSeed] = useState(0);
  const [lastRefresh, setLastRefresh] = useState(null);

  const [dim, setDim] = useState('all');
  const [secDims, setSecDims] = useState([]);
  const [sortBy, setSortBy] = useState('dim');
  const [search, setSearch] = useState('');
  const [rangeKey, setRangeKey] = useState('6h');
  const [stateFilter, setStateFilter] = useState(null); // null = 全部；'ok'/'warn'/'risk'/'low'

  const [detail, setDetail] = useState(null);

  useEffect(() => {
    let cancelled = false;
    setLoading(true);
    setError(null);
    setMockMode(false);
    (async () => {
      try {
        const [cat, rt] = await Promise.all([
          fetchMetricCatalog({ includeLow: false }),
          fetchRealtimeMetrics().catch(() => null),
        ]);
        if (cancelled) return;
        setCatalog(Array.isArray(cat) ? cat : []);
        setRealtime(rt);
        setLastRefresh(new Date());
        const ids = Object.keys(REALTIME_MAP);
        const results = await Promise.all(
          ids.map(async (id) => {
            try {
              const r = await fetchGovernedMetric(id, { from: new Date(Date.now() - 6 * 3600_000).toISOString() });
              return { id, r };
            } catch {
              return { id, r: null };
            }
          })
        );
        if (cancelled) return;
        const next = {};
        results.forEach(({ id, r }) => { next[id] = r; });
        setSeries(next);
      } catch (e) {
        if (cancelled) return;
        setError(e.message || '指标数据加载失败');
        setMockMode(true);
      } finally {
        if (!cancelled) setLoading(false);
      }
    })();
    const timer = setInterval(async () => {
      try {
        const rt = await fetchRealtimeMetrics();
        if (!cancelled) { setRealtime(rt); setSeed((s) => s + 1); setLastRefresh(new Date()); }
      } catch { /* 保持上次值，不打断 UI */ }
    }, 5000);
    return () => { cancelled = true; clearInterval(timer); };
  }, []);

  const computed = useMemo(() => {
    const out = {};
    catalog.forEach((entry) => {
      const mapped = REALTIME_MAP[entry.metricId];
      let current = null;
      let deltaPct = null;
      let points = null;
      if (mapped && series[entry.metricId] && series[entry.metricId].points) {
        const pts = series[entry.metricId].points.filter((p) => p.value !== null);
        points = pts;
        if (pts.length > 0) {
          const scale = mapped.scale ?? 1;
          current = pts[pts.length - 1].value * scale;
          const first = pts.find((p) => p.value !== 0 && p.value !== null);
          if (first && first.value !== 0) {
            deltaPct = ((current / scale - first.value) / Math.abs(first.value)) * 100;
          }
        }
      }
      if (current === null && mapped && realtime && realtime[mapped.field] !== undefined && realtime[mapped.field] !== null) {
        const scale = mapped.scale ?? 1;
        current = realtime[mapped.field] * scale;
        if (!points) points = [];
      }
      if (current === null && mockMode) {
        current = seededValue(entry.metricId, Math.floor(Date.now() / 5000));
      }
      out[entry.metricId] = { current, deltaPct, points, hasValue: current !== null && !Number.isNaN(current) };
    });
    return out;
  }, [catalog, series, realtime, mockMode]);

  // 状态计数（用于顶部 chip）
  const stateCounts = useMemo(() => {
    const counts = { ok: 0, warn: 0, risk: 0, low: 0 };
    catalog.forEach((entry) => {
      const c = computed[entry.metricId] || {};
      counts[computeStateKind(entry, c.hasValue, c.deltaPct)] += 1;
    });
    return counts;
  }, [catalog, computed]);

  const filtered = useMemo(() => {
    const q = search.trim().toLowerCase();
    let list = catalog.filter((entry) => {
      if (dim !== 'all' && entry.dimension !== dim) return false;
      if (secDims.length > 0 && !secDims.includes(entry.subDimension)) return false;
      if (q) {
        const hay = `${entry.metricId} ${entry.displayName} ${entry.definition}`.toLowerCase();
        if (!hay.includes(q)) return false;
      }
      if (stateFilter) {
        const c = computed[entry.metricId] || {};
        const kind = computeStateKind(entry, c.hasValue, c.deltaPct);
        if (kind !== stateFilter) return false;
      }
      return true;
    });
    const priorityRank = { 高: 0, 中: 1, 低: 2, HIGH: 0, MEDIUM: 1, LOW: 2 };
    const dimRank = { D1: 0, D2: 1, D3: 2, D4: 3, D5: 4, D6: 5, D6: 5, D7: 6 };
    if (sortBy === 'dim') {
      list = [...list].sort((a, b) =>
        (dimRank[a.dimension] ?? 9) - (dimRank[b.dimension] ?? 9)
        || a.subDimension.localeCompare(b.subDimension, 'zh-CN')
        || (priorityRank[a.businessPriority] ?? 9) - (priorityRank[b.businessPriority] ?? 9));
    } else if (sortBy === 'delta') {
      list = [...list].sort((a, b) => {
        const da = Math.abs(computed[a.metricId]?.deltaPct ?? -Infinity);
        const db = Math.abs(computed[b.metricId]?.deltaPct ?? -Infinity);
        return db - da;
      });
    } else {
      const stateRank = (entry) => {
        const c = computed[entry.metricId] || {};
        return { risk: 0, warn: 1, ok: 2 }[computeStateKind(entry, c.hasValue, c.deltaPct)] ?? 3;
      };
      list = [...list].sort((a, b) => stateRank(a) - stateRank(b));
    }
    return list;
  }, [catalog, dim, secDims, search, sortBy, stateFilter, computed]);

  const subDimensionOptions = useMemo(() => {
    if (dim === 'all') return [];
    return [...new Set(catalog.filter((e) => e.dimension === dim).map((e) => e.subDimension))].sort((a, b) => a.localeCompare(b, 'zh-CN'));
  }, [catalog, dim]);

  // 按一级维度 D1-D7 分组（DEMO 一致：外层 D 卡片 + 内部 sub_dimension 二级维度分组）
  const groupedByDim = useMemo(() => {
    const dimOrder = ['D1', 'D2', 'D3', 'D4', 'D5', 'D6', 'D7'];
    return dimOrder
      .map((d) => ({
        dim: d,
        dimLabel: (DIMS.find((x) => x.key === d) || {}).label || d,
        items: filtered.filter((e) => e.dimension === d),
      }))
      .filter((g) => g.items.length > 0);
  }, [filtered]);

  // 标记对比组（同 subDimension + 至少 2 个 + 业务优先级高/中）
  const comparedSet = useMemo(() => {
    const set = new Set();
    groupedByDim.forEach((g) => {
      const subMap = {};
      g.items.forEach((e) => { (subMap[e.subDimension] = subMap[e.subDimension] || []).push(e); });
      Object.values(subMap).forEach((group) => {
        if (group.length >= 2) {
          group.forEach((e) => { if (e.businessPriority === 'HIGH' || e.businessPriority === 'MEDIUM') set.add(e.metricId); });
        }
      });
    });
    return set;
  }, [groupedByDim]);

  const openDetail = useCallback(async (entry) => {
    const points = (series[entry.metricId] && series[entry.metricId].points) || null;
    const c = computed[entry.metricId] || {};
    const kind = computeStateKind(entry, c.hasValue, c.deltaPct);
    const detailObj = {
      entry,
      points,
      current: c.current ?? null,
      deltaPct: c.deltaPct ?? null,
      kind,
      status: series[entry.metricId]?.status || null,
      source: series[entry.metricId]?.source || null,
      sourceUpdatedAt: series[entry.metricId]?.sourceUpdatedAt || null,
      freshnessSeconds: series[entry.metricId]?.freshnessSeconds,
    };
    setDetail(detailObj);
    // 若列表中尚未查询过（governed query 未命中），打开时再拉一次单点
    if (!points) {
      try {
        const r = await fetchGovernedMetric(entry.metricId, { from: new Date(Date.now() - 6 * 3600_000).toISOString() });
        setDetail((prev) => prev && prev.entry.metricId === entry.metricId ? {
          ...prev,
          points: r?.points || null,
          status: r?.status || prev.status,
          source: r?.source || prev.source,
          sourceUpdatedAt: r?.sourceUpdatedAt || prev.sourceUpdatedAt,
          freshnessSeconds: r?.freshnessSeconds,
        } : prev);
      } catch { /* 保持空，由 DetailModalBody 按 status 渲染 */ }
    }
  }, [series, computed]);

  const retryDetail = useCallback(async () => {
    if (!detail) return;
    try {
      const r = await fetchGovernedMetric(detail.entry.metricId, { from: new Date(Date.now() - 6 * 3600_000).toISOString() });
      setDetail((prev) => prev ? { ...prev, points: r?.points || null, status: r?.status || prev.status, source: r?.source || prev.source, sourceUpdatedAt: r?.sourceUpdatedAt || prev.sourceUpdatedAt, freshnessSeconds: r?.freshnessSeconds } : prev);
    } catch { /* ignore */ }
  }, [detail]);

  const range = TIME_RANGES.find((t) => t.key === rangeKey) || TIME_RANGES[1];
  // 卡片列数：大屏(≥lg)每行 4 个，中屏 3，小屏 2，超窄 1（侧边栏 200px 后内容区更宽）
  const screens = useBreakpoint();
  const cols = (screens.xxl || screens.xl || screens.lg) ? 4 : (screens.md ? 3 : (screens.sm ? 2 : 1));
  const cardGrid = { display: 'grid', gridTemplateColumns: `repeat(${cols}, minmax(0, 1fr))`, gap: 10 };
  const refreshTimeText = lastRefresh ? lastRefresh.toLocaleTimeString('zh-CN', { hour12: false }) : '—';

  return (
    <div data-testid="metrics-monitor-page" style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
      {/* 顶部：实时状态条 + 状态 chip + 时间范围 */}
      <div style={{
        padding: '12px 16px',
        display: 'flex',
        alignItems: 'center',
        gap: 16,
        flexWrap: 'wrap',
        background: 'linear-gradient(90deg,#f0f7ff,#fff)',
        border: '1px solid #e6ebf0',
        borderRadius: 8,
      }}>
        <div style={{ display: 'flex', alignItems: 'center', gap: 8, fontWeight: 700, fontSize: 13 }}>
          <span style={{ width: 8, height: 8, borderRadius: '50%', background: mockMode ? '#faad14' : '#52c41a' }} />
          实时监控
          <span style={{ fontWeight: 400, color: 'rgba(0,0,0,.45)', fontSize: 12 }}>
            指标面板 · {mockMode ? '模拟数据' : '5s 刷新'} · 范围 {range.label}
          </span>
        </div>
        {/* 状态 chip（可点击筛选） */}
        <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap' }}>
          {STATE_KINDS.map((k) => {
            const active = stateFilter === k.key;
            const c = k.color;
            return (
              <span
                key={k.key}
                role="button"
                tabIndex={0}
                onClick={() => setStateFilter(active ? null : k.key)}
                onKeyDown={(e) => { if (e.key === 'Enter' || e.key === ' ') setStateFilter(active ? null : k.key); }}
                data-testid={`state-chip-${k.key}`}
                style={{
                  padding: '3px 10px',
                  borderRadius: 14,
                  fontSize: 12,
                  fontWeight: 600,
                  cursor: 'pointer',
                  border: `1px solid ${c.border}`,
                  background: active ? c.active : c.bg,
                  color: c.text,
                  transition: 'all .15s',
                }}
                onMouseEnter={(e) => { if (!active) e.currentTarget.style.background = c.hover; }}
                onMouseLeave={(e) => { if (!active) e.currentTarget.style.background = c.bg; }}
              >
                {k.label} {stateCounts[k.key]}
              </span>
            );
          })}
        </div>
        <div style={{ flex: 1, display: 'flex', alignItems: 'center', gap: 8, fontSize: 11, color: 'rgba(0,0,0,.45)' }}>
          <ClockCircleOutlined />
          确定性数据 · 刷新于 {refreshTimeText}
        </div>
        <Segmented
          size="small"
          value={rangeKey}
          onChange={setRangeKey}
          options={TIME_RANGES.map((t) => ({ value: t.key, label: t.label }))}
        />
      </div>

      {error && <ApiErrorAlert error={error} />}

      {/* 行 1：一级维度 Segmented */}
      <Segmented
        value={dim}
        onChange={(v) => { setDim(v); setSecDims([]); }}
        options={DIMS.map((d) => ({ value: d.key, label: d.label }))}
        style={{ overflowX: 'auto' }}
      />

      {/* 行 2：排序 + 搜索 */}
      <div style={{ display: 'flex', alignItems: 'center', gap: 12, flexWrap: 'wrap' }}>
        <Segmented size="small" value={sortBy} onChange={setSortBy} options={SORT_OPTIONS} />
        <Input.Search
          allowClear
          placeholder="搜索指标名称 / ID / 口径"
          style={{ flex: 1, minWidth: 200, maxWidth: 360 }}
          onChange={(e) => setSearch(e.target.value)}
        />
        <span style={{ fontSize: 12, color: 'rgba(0,0,0,.45)', flexShrink: 0 }}>
          命中 <b data-testid="hit-count">{filtered.length}</b> 个
        </span>
      </div>

      {/* 行 3：二级维度 chips */}
      {dim !== 'all' && subDimensionOptions.length > 0 && (
        <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
          {subDimensionOptions.map((sd) => {
            const active = secDims.includes(sd);
            return (
              <span
                key={sd}
                role="button"
                tabIndex={0}
                onClick={() => setSecDims((prev) => (active ? prev.filter((x) => x !== sd) : [...prev, sd]))}
                onKeyDown={(e) => { if (e.key === 'Enter' || e.key === ' ') setSecDims((prev) => (active ? prev.filter((x) => x !== sd) : [...prev, sd])); }}
                style={{
                  padding: '3px 10px',
                  borderRadius: 12,
                  fontSize: 12,
                  cursor: 'pointer',
                  border: active ? '1px solid #1677ff' : '1px solid #d9d9d9',
                  background: active ? '#e6f4ff' : '#fff',
                  color: active ? '#1677ff' : 'rgba(0,0,0,.65)',
                }}
              >
                {sd}
              </span>
            );
          })}
        </div>
      )}

      {/* 卡片区：按二级维度分组（sortBy='dim'）或平铺 */}
      <Spin spinning={loading}>
        {filtered.length === 0 ? (
          <Empty description={search ? '没有命中指标，换一个关键词试试' : '该维度暂无指标'} style={{ padding: 40 }} />
        ) : sortBy === 'dim' ? (
          <div style={{ display: 'flex', flexDirection: 'column', gap: 16 }}>
            {groupedByDim.map((g) => {
              // zone-tag 配色（DEMO tag-l1..4）：D1 蓝 / D2 紫 / D3 绿 / D4-D7 橙
              const tag = g.dim === 'D1' ? { bg: '#e6f4ff', c: '#1677ff' }
                : g.dim === 'D2' ? { bg: '#f9f0ff', c: '#722ed1' }
                : g.dim === 'D3' ? { bg: '#f6ffed', c: '#52c41a' }
                : { bg: '#fff7e6', c: '#d48806' };
              const subMap = {};
              g.items.forEach((e) => { (subMap[e.subDimension] = subMap[e.subDimension] || []).push(e); });
              const subDims = Object.keys(subMap);
              return (
                <div key={g.dim} style={{ background: '#fff', borderRadius: 8, boxShadow: '0 1px 2px rgba(0,0,0,.04)', padding: '16px 18px' }}>
                  {/* 一级维度 header：zone-tag + 字典名 + "N 个指标 · M 个二级维度" */}
                  <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', marginBottom: 4 }}>
                    <div style={{ display: 'flex', alignItems: 'center', gap: 8, fontSize: 15, fontWeight: 600, color: 'rgba(0,0,0,.88)' }}>
                      <span style={{ fontSize: 11, padding: '1px 6px', borderRadius: 3, fontWeight: 500, background: tag.bg, color: tag.c }}>{g.dim}</span>
                      {g.dimLabel}
                    </div>
                    <span style={{ fontSize: 12, color: 'rgba(0,0,0,.45)' }}>{g.items.length} 个指标 · {subDims.length} 个二级维度</span>
                  </div>
                  {/* 二级维度分组（字典 sub_dimension 名） */}
                  {subDims.map((s2) => (
                    <div key={s2}>
                      <div style={{ display: 'flex', alignItems: 'center', gap: 8, margin: '12px 0 10px', paddingLeft: 8, borderLeft: '3px solid #d9d9d9' }}>
                        <span style={{ fontSize: 12, fontWeight: 600, color: 'rgba(0,0,0,.65)' }}>{s2}</span>
                        <span style={{ fontSize: 11, color: 'rgba(0,0,0,.45)' }}>{subMap[s2].length} 个</span>
                      </div>
                      <div style={cardGrid}>
                        {subMap[s2].map((entry) => (
                          <MetricTile
                            key={entry.metricId}
                            entry={entry}
                            current={computed[entry.metricId]?.current ?? null}
                            deltaPct={computed[entry.metricId]?.deltaPct ?? null}
                            sparkData={computed[entry.metricId]?.points}
                            mockMode={mockMode}
                            onOpen={openDetail}
                            isCompared={comparedSet.has(entry.metricId)}
                          />
                        ))}
                      </div>
                    </div>
                  ))}
                </div>
              );
            })}
          </div>
        ) : (
          <div style={cardGrid}>
            {filtered.map((entry) => (
              <MetricTile
                key={entry.metricId}
                entry={entry}
                current={computed[entry.metricId]?.current ?? null}
                deltaPct={computed[entry.metricId]?.deltaPct ?? null}
                sparkData={computed[entry.metricId]?.points}
                mockMode={mockMode}
                onOpen={openDetail}
                isCompared={comparedSet.has(entry.metricId)}
              />
            ))}
          </div>
        )}
      </Spin>

      {/* 详情下钻弹窗：DEMO v25.4 catDetail 结构（三块统计 + 趋势 + 信息网格 + 口径 + chips） */}
      <Modal
        open={!!detail}
        onCancel={() => setDetail(null)}
        footer={null}
        width={880}
        title={detail ? `📈 ${detail.entry.metricId} · ${detail.entry.displayName}` : ''}
      >
        {detail && (
          <DetailModalBody detail={detail} range={range} onRetry={retryDetail} />
        )}
      </Modal>

      {/* 页脚说明 */}
      <div style={{ fontSize: 11, color: 'rgba(0,0,0,.45)', padding: '4px 2px', lineHeight: 1.6 }}>
        📌 本页对齐指标字典：默认展示 <b>78 个有效指标</b>（84 − 6 灰标暂不加）。
        展示原则：埋点原子化 / 展示聚合化；环比采用<b>四象限语义</b>（时延↑红=向坏、UV↑绿=向好）；
        需外部输入/待评测的指标如实标注，不渲染为 0 或「正常」。
        {mockMode && <span style={{ color: '#faad14' }}> 当前为模拟数据兜底（后端不可达）。</span>}
      </div>
    </div>
  );
}
