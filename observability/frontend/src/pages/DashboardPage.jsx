import React, { useCallback, useEffect, useMemo, useState } from 'react';
import MetricCard from '../components/MetricCard';
import ZoneBadge from '../components/dashboard/ZoneBadge';
import DiagnosisInsightStrip from '../components/dashboard/DiagnosisInsightStrip';
import { fetchClockSkewRejections, fetchMetricBatch, fetchMetricCatalog } from '../api/client';
import useGlobalRefresh from '../hooks/useGlobalRefresh';
import { useAppContext } from '../context/AppContext';
import { useDisplayConfig } from './display-config/DisplayConfigContext';
import {
  buildSamples,
  collectDashboardMetricIds,
  evaluateCard,
  isDashboardZoneVisible,
  resolveDashboardMetricId,
} from './display-config/evaluateDashboard';
import { presentDashboardCard } from './display-config/dashboardPresentation';
import { presentDashboardDelta, sparkDisplaySeries } from './display-config/dashboardSpark';
import { buildDiagnosisInsight } from './display-config/diagnosisInsight';
import { rangeToQuery } from './metric-monitor/metricMonitorModel';
import { windowSecondsForRange } from './display-config/displayFormula';

const WINDOW_LABEL = {
  '30m': '近 30m',
  '1h': '近 1h',
  '6h': '近 6h',
  '24h': '近 24h',
  '7d': '近 7d',
};
const SUPPORTED_DASHBOARD_RANGES = new Set(['30m', '1h', '6h', '24h']);
/** 总览大屏默认周期：与 AppContext.timeRange 初值保持一致 */
const DEFAULT_DASHBOARD_RANGE = '24h';

function DashboardPage() {
  const { config } = useDisplayConfig();
  const { state } = useAppContext();
  const [batch, setBatch] = useState({});
  const [catalog, setCatalog] = useState([]);
  const [clockSkewRejectionCount, setClockSkewRejectionCount] = useState(null);
  const [error, setError] = useState(null);
  // ★ 加载态初值必须是 true（0915 空态误导修复）：
  //   组件一挂载就要开始渲染，而 batch 至少要到下一帧才回来。
  //   没有这个标志时，首屏 ~400ms 里 24 张卡会全部渲染成灰色「暂无数据」。
  const [loading, setLoading] = useState(true);

  const metricIds = useMemo(() => collectDashboardMetricIds(config), [config]);
  const dashboardRange = SUPPORTED_DASHBOARD_RANGES.has(state.timeRange) ? state.timeRange : DEFAULT_DASHBOARD_RANGE;
  const windowSeconds = windowSecondsForRange(dashboardRange);
  const catalogById = useMemo(
    () => new Map((catalog || []).filter((entry) => entry?.metricId).map((entry) => [entry.metricId, entry])),
    [catalog],
  );

  useEffect(() => {
    let active = true;
    fetchMetricCatalog({ includeLow: true })
      .then((payload) => {
        if (!active) return;
        setCatalog(Array.isArray(payload) ? payload : (payload?.metrics || []));
      })
      .catch(() => {
        if (active) setError('指标目录加载失败，卡片将按原始样本展示。');
      });
    return () => { active = false; };
  }, []);

  const loadMetrics = useCallback(async () => {
    // Keep the displayed range and the governed query range identical. The
    // backend intentionally caps batch queries at 24h; unsupported persisted
    // state falls back to DEFAULT_DASHBOARD_RANGE (24h) instead of silently
    // relabelling a 24h query as 7d.
    setLoading(true);
    try {
      const range = rangeToQuery(dashboardRange);
      const batchP = metricIds.length
        ? fetchMetricBatch({
          metricIds,
          from: range.from,
          to: range.to,
          step: range.step,
        })
        : Promise.resolve({});
      const [batchResult, skewResult] = await Promise.allSettled([
        batchP,
        fetchClockSkewRejections(),
      ]);
      const errors = [];
      if (batchResult.status === 'fulfilled') {
        setBatch(batchResult.value || {});
      } else {
        errors.push(batchResult.reason?.message || 'batch failed');
      }
      const skewPayload = skewResult.status === 'fulfilled' ? skewResult.value : null;
      const skewCount = Number(skewPayload?.count);
      setClockSkewRejectionCount(
        skewPayload?.sourceStatus === 'FRESH' && Number.isSafeInteger(skewCount) && skewCount >= 0
          ? skewCount
          : null,
      );
      setError(errors.length ? errors.join('；') : null);
    } finally {
      // 无论成功失败都要落地 loading，否则首屏会永远停在骨架上。
      setLoading(false);
    }
  }, [metricIds, dashboardRange]);

  useEffect(() => {
    loadMetrics();
  }, [loadMetrics]);
  useGlobalRefresh(loadMetrics);

  const samples = useMemo(() => buildSamples(batch, null, catalog), [batch, catalog]);
  const diagnosis = useMemo(() => buildDiagnosisInsight({
    config,
    samples,
    catalogEntries: catalog,
    windowLabel: WINDOW_LABEL[dashboardRange] || WINDOW_LABEL[DEFAULT_DASHBOARD_RANGE],
  }), [config, samples, catalog, dashboardRange]);

  if (!config) {
    return (
      <div style={{ textAlign: 'center', padding: '80px 20px', color: 'rgba(0,0,0,.25)', fontSize: 14 }}>
        {error ? `数据加载失败，正在重试… ${error}` : '正在加载展示配置…'}
      </div>
    );
  }

  const zones = config?.dashboard?.zones || [];

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 20 }}>
      {error && (
        <div style={{
          padding: 10, background: '#fff2f0', border: '1px solid #ffccc7',
          borderRadius: 6, color: '#ff4d4f', fontSize: 12,
        }}>
          后端数据加载失败，请检查后端服务 — {error}
        </div>
      )}
      {zones.filter(isDashboardZoneVisible).map((zone) => {
        if (zone.kind === 'diagnosis') {
          /* ★ 落定信号必须由父级传入（2026-09-18）：`diagnosis` 是 `useMemo` 的产物，
             首屏（数据未到）就是一个非 null 对象 ⇒ 子组件无法靠 `insight == null`
             判断"数据到没到"，会把加载中误读成"确实没有行"。
             `loading` 在 `fetchMetricBatch` 前后翻转，才是真正的落定边界。 */
          return <DiagnosisInsightStrip key={zone.id} insight={diagnosis} loading={loading} />;
        }
        return (
          <div key={zone.id}>
            <div style={sectionHeaderStyle(zone.color || '#1677ff')}>
              {zone.letter && <ZoneBadge letter={zone.letter} color={zone.color || '#1677ff'} />}
              {zone.name}
            </div>
            <div style={metricGridStyle}>
              {(zone.cards || []).map((card) => {
                const evaluated = evaluateCard(card, samples, windowSeconds, { loading });
                const presented = presentDashboardCard(card, evaluated, catalog);
                const primaryId = resolveDashboardMetricId(card.primary?.expr);
                const entry = catalogById.get(primaryId) || catalogById.get(card.primary?.expr);
                const sparkData = sparkDisplaySeries(card.primary?.expr, batch[primaryId], entry);
                // 与主数值同源：presented.empty 为真时不给 delta（否则会用 toMetricView 的
                // 混算口径标出一个主数值根本没给出的变化率，见 dashboardSpark.presentDashboardDelta）
                const change = presentDashboardDelta(sparkData, entry, { empty: presented.empty });
                const isLatencySampleCard = ['RUN-004', 'RUN-005'].includes(primaryId);
                return (
                  <MetricCard
                    key={card.id}
                    label={presented.title}
                    primaryLabel={presented.primaryLabel}
                    title={presented.hint}
                    value={presented.value}
                    unit={presented.unit}
                    subLines={presented.subLines}
                    sparkData={sparkData}
                    sparkColor={zone.color || '#1677ff'}
                    delta={change.text}
                    deltaUp={change.deltaUp}
                    deltaNote={change.text ? change.note : null}
                    clockSkewRejectionCount={isLatencySampleCard ? clockSkewRejectionCount : null}
                    sourceStatus={evaluated.status || (evaluated.value == null ? 'NO_DATA' : 'FRESH')}
                    empty={presented.empty}
                    // 只有该卡自身被判 LOADING 时才进骨架态；全局刷新期间已显示的值不动
                    loading={evaluated.status === 'LOADING'}
                    emptyText={emptyTextForStatus(evaluated.status, evaluated.error)}
                  />
                );
              })}
            </div>
          </div>
        );
      })}
    </div>
  );
}

export function emptyTextForStatus(status, error) {
  // 加载态有自己的口径：不能借用「暂无数据」，否则等于在数还没到时就宣称无数据（0915）
  if (status === 'LOADING') return '加载中…';
  if (status === 'WAITING_EXTERNAL') return '需外部输入';
  if (status === 'WAITING_EVALUATION') return '待评测';
  if (status === 'WAITING_SOURCE') return '待数据源';
  if (status === 'NO_DATA' || status === 'EMPTY') return '暂无数据';
  return error ? '待数据' : '暂无';
}

function sectionHeaderStyle(color) {
  return {
    fontSize: 13,
    fontWeight: 600,
    color: 'rgba(0,0,0,.65)',
    marginBottom: 12,
    display: 'flex',
    alignItems: 'center',
    gap: 8,
    paddingLeft: 10,
    borderLeft: `3px solid ${color}`,
  };
}

const metricGridStyle = {
  display: 'grid',
  gridTemplateColumns: 'repeat(auto-fit, minmax(min(100%, 260px), 1fr))',
  gap: 16,
};

export default DashboardPage;
