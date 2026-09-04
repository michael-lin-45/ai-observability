import React, { useCallback, useEffect, useMemo, useState } from 'react';
import MetricCard from '../components/MetricCard';
import ZoneBadge from '../components/dashboard/ZoneBadge';
import { fetchMetricBatch, fetchRealtimeMetrics } from '../api/client';
import usePolling from '../hooks/usePolling';
import DiagnosisSummary4Cards from '../components/dashboard/DiagnosisSummary4Cards';
import { useAppContext } from '../context/AppContext';
import { useDisplayConfig } from './display-config/DisplayConfigContext';
import {
  buildSamples,
  collectDashboardMetricIds,
  evaluateCard,
} from './display-config/evaluateDashboard';
import { rangeToQuery } from './metric-monitor/metricMonitorModel';
import { windowSecondsForRange } from './display-config/displayFormula';

const DIAG_STYLE = [
  { bg: '#fff7f7', border: '#ffccc7' },
  { bg: '#fffbe6', border: '#ffe58f' },
  { bg: '#faf5ff', border: '#d3adf7' },
  { bg: '#f6ffed', border: '#b7eb8f' },
];

function DashboardPage() {
  const { config } = useDisplayConfig();
  const { state } = useAppContext();
  const [metrics, setMetrics] = useState(null);
  const [batch, setBatch] = useState({});
  const [error, setError] = useState(null);

  const metricIds = useMemo(() => collectDashboardMetricIds(config), [config]);
  const windowSeconds = windowSecondsForRange(state.timeRange);

  const loadMetrics = useCallback(async () => {
    const range = rangeToQuery(
      state.timeRange === '7d' ? '24h' : (['1h', '6h', '24h'].includes(state.timeRange) ? state.timeRange : '6h'),
    );
    const realtimeP = fetchRealtimeMetrics();
    const batchP = metricIds.length
      ? fetchMetricBatch({
        metricIds,
        from: range.from,
        to: range.to,
        step: range.step,
      })
      : Promise.resolve({});
    const [realtimeResult, batchResult] = await Promise.allSettled([realtimeP, batchP]);
    const errors = [];
    if (realtimeResult.status === 'fulfilled') {
      if (realtimeResult.value) setMetrics(realtimeResult.value);
    } else {
      errors.push(realtimeResult.reason?.message || 'realtime failed');
    }
    if (batchResult.status === 'fulfilled') {
      setBatch(batchResult.value || {});
    } else {
      errors.push(batchResult.reason?.message || 'batch failed');
    }
    setError(errors.length ? errors.join('；') : null);
  }, [metricIds, state.timeRange]);

  usePolling(loadMetrics, 3000, true);

  useEffect(() => {
    if (metricIds.length) {
      loadMetrics();
    }
  }, [metricIds, loadMetrics]);

  const samples = useMemo(() => buildSamples(batch, metrics), [batch, metrics]);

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
      {zones.map((zone) => {
        if (zone.kind === 'diagnosis') {
          const items = (zone.cards || []).map((card, index) => {
            const evaluated = evaluateCard(card, samples, windowSeconds);
            const style = DIAG_STYLE[index % DIAG_STYLE.length];
            return {
              key: card.id,
              name: card.title,
              color: card.color || '#1677ff',
              bg: style.bg,
              border: style.border,
              tab: 'diagnosis',
              value: evaluated.value == null ? '-' : formatDash(evaluated.value),
              sub: evaluated.secondary.map((s) => `${s.label || ''} ${s.value == null ? '—' : formatDash(s.value)}`).join(' · ')
                || card.primary?.label || '',
              sourceStatus: evaluated.value == null ? 'UNAVAILABLE' : 'FRESH',
            };
          });
          return <DiagnosisSummary4Cards key={zone.id} items={items} />;
        }
        return (
          <div key={zone.id}>
            <div style={sectionHeaderStyle(zone.color || '#1677ff')}>
              {zone.letter && <ZoneBadge letter={zone.letter} color={zone.color || '#1677ff'} />}
              {zone.name}
            </div>
            <div style={metricGridStyle}>
              {(zone.cards || []).map((card) => {
                const evaluated = evaluateCard(card, samples, windowSeconds);
                const sub = evaluated.secondary
                  .map((item) => `${item.label || ''} ${item.value == null ? '—' : formatDash(item.value)}`)
                  .join(' · ');
                return (
                  <MetricCard
                    key={card.id}
                    label={card.title}
                    value={evaluated.value == null ? '-' : formatDash(evaluated.value)}
                    unit=""
                    sub={sub || card.primary?.label || ''}
                    sourceStatus={evaluated.value == null ? 'UNAVAILABLE' : 'FRESH'}
                    metricId={card.primary?.expr}
                    empty={evaluated.value == null}
                    emptyText={evaluated.error ? '待数据' : '暂无'}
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

function formatDash(value) {
  if (value == null || Number.isNaN(Number(value))) return '-';
  const n = Number(value);
  if (Math.abs(n) >= 1000) return n.toLocaleString('zh-CN', { maximumFractionDigits: 1 });
  if (Number.isInteger(n)) return String(n);
  return n.toFixed(Math.abs(n) >= 10 ? 1 : 2);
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
