import React, { useCallback, useEffect, useMemo, useState } from 'react';
import MetricCard from '../components/MetricCard';
import ZoneBadge from '../components/dashboard/ZoneBadge';
import DiagnosisInsightStrip from '../components/dashboard/DiagnosisInsightStrip';
import { fetchMetricBatch, fetchMetricCatalog } from '../api/client';
import useGlobalRefresh from '../hooks/useGlobalRefresh';
import { useAppContext } from '../context/AppContext';
import { useDisplayConfig } from './display-config/DisplayConfigContext';
import {
  buildSamples,
  collectDashboardMetricIds,
  evaluateCard,
  isDashboardZoneVisible,
} from './display-config/evaluateDashboard';
import { presentDashboardCard } from './display-config/dashboardPresentation';
import { presentWindowChange, sparkDisplaySeries } from './display-config/dashboardSpark';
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

function DashboardPage() {
  const { config } = useDisplayConfig();
  const { state } = useAppContext();
  const [batch, setBatch] = useState({});
  const [catalog, setCatalog] = useState([]);
  const [error, setError] = useState(null);

  const metricIds = useMemo(() => collectDashboardMetricIds(config), [config]);
  const windowSeconds = windowSecondsForRange(state.timeRange);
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
    const range = rangeToQuery(
      state.timeRange === '7d' ? '24h' : (['1h', '6h', '24h'].includes(state.timeRange) ? state.timeRange : '6h'),
    );
    const batchP = metricIds.length
      ? fetchMetricBatch({
        metricIds,
        from: range.from,
        to: range.to,
        step: range.step,
      })
      : Promise.resolve({});
    const [batchResult] = await Promise.allSettled([batchP]);
    const errors = [];
    if (batchResult.status === 'fulfilled') {
      setBatch(batchResult.value || {});
    } else {
      errors.push(batchResult.reason?.message || 'batch failed');
    }
    setError(errors.length ? errors.join('；') : null);
  }, [metricIds, state.timeRange]);

  useEffect(() => {
    loadMetrics();
  }, [loadMetrics]);
  useGlobalRefresh(loadMetrics);

  const samples = useMemo(() => buildSamples(batch, null, catalog), [batch, catalog]);
  const diagnosis = useMemo(() => buildDiagnosisInsight({
    config,
    samples,
    catalogEntries: catalog,
    windowLabel: WINDOW_LABEL[state.timeRange] || '近 6h',
  }), [config, samples, catalog, state.timeRange]);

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
          return <DiagnosisInsightStrip key={zone.id} insight={diagnosis} />;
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
                const presented = presentDashboardCard(card, evaluated, catalog);
                const primaryId = String(card.primary?.expr || '').replace(/^P\d+\(([A-Z]{2,8}-\d{3})\)$/, '$1');
                const entry = catalogById.get(primaryId) || catalogById.get(card.primary?.expr);
                const sparkData = sparkDisplaySeries(card.primary?.expr, batch[primaryId] || batch[entry?.metricId], entry);
                const change = presentWindowChange(sparkData, entry);
                return (
                  <MetricCard
                    key={card.id}
                    label={presented.title}
                    title={presented.hint}
                    value={presented.value}
                    unit={presented.unit}
                    subLines={presented.subLines}
                    sparkData={sparkData}
                    sparkColor={zone.color || '#1677ff'}
                    delta={change.text}
                    deltaUp={change.deltaUp}
                    deltaNote={change.text ? change.note : null}
                    sourceStatus={evaluated.status || (evaluated.value == null ? 'UNAVAILABLE' : 'FRESH')}
                    empty={presented.empty}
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

function emptyTextForStatus(status, error) {
  if (status === 'WAITING_EXTERNAL') return '需外部输入';
  if (status === 'WAITING_EVALUATION') return '待评测';
  if (status === 'WAITING_SOURCE') return '待数据源';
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
