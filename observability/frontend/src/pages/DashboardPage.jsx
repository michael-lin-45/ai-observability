import { phrase } from '../i18n/phrases';
import { useI18n } from '../i18n/I18nProvider';
import { dashboardZoneName } from '../i18n/metricPresentation';
import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import MetricCard from '../components/MetricCard';
import MetricSourceUpdate from '../components/MetricSourceUpdate';
import CrossSystemCoverageBadge from '../components/metrics/CrossSystemCoverageBadge';
import ZoneBadge from '../components/dashboard/ZoneBadge';
import useObsDisplayOption from '../hooks/useObsDisplayOption';
import DiagnosisInsightStrip from '../components/dashboard/DiagnosisInsightStrip';
import { fetchClockSkewRejections, fetchMetricBatch, fetchMetricCatalog } from '../api/client';
import useGlobalRefresh from '../hooks/useGlobalRefresh';
import { fetchWithScopeValidation, useScopedQuery } from '../hooks/useScopedQuery';
import useMetricDisplayRange from '../hooks/useMetricDisplayRange';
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
import { rangeToQuery } from '../lib/metricDisplayWindow';
import { withQuerySystemKey } from './metric-monitor/metricMonitorModel';
import { windowSecondsForRange } from './display-config/displayFormula';
import { visibleLetters } from './display-config/displayConfigModel';

const WINDOW_LABEL = {
  '30m': '近 30m',
  '1h': '近 1h',
  '6h': '近 6h',
  '12h': '近 12h',
  '24h': '近 24h',
  '7d': '近 7d',
  '30d': '近 30d',
  '90d': '近 90d',
};
const EMPTY_BATCH = Object.freeze({});
const DEMO_SOURCE_LABEL = Object.freeze({ FRESH: '新鲜', STALE: '数据陈旧' });

function DashboardPage() {
  const { locale } = useI18n();
  const { config } = useDisplayConfig();
  const dashboardRange = useMetricDisplayRange();
  const {
    ready, mode, systemKey, scopeParams, scopeGeneration, validateScope,
    expectedSystems, expectedAccessRevision, expectedRollupRevision,
    selectionInvalidReason, scope, isCurrent,
  } = useScopedQuery({ requiredPermissions: ['OBS_DASHBOARD_READ', 'OBS_METRICS_READ'] });
  const [batchState, setBatchState] = useState(null);
  const [catalog, setCatalog] = useState([]);
  const [clockSkewRejectionCount, setClockSkewRejectionCount] = useState(null);
  const [error, setError] = useState(null);
  /** L8 范围门提示（与后端 fetch 错误分横幅呈现，不混同为故障） */
  const [scopeHint, setScopeHint] = useState(null);
  const batchAbortRef = useRef(null);
  // ★ 加载态初值必须是 true（0915 空态误导修复）：
  //   组件一挂载就要开始渲染，而 batch 至少要到下一帧才回来。
  //   没有这个标志时，首屏 ~400ms 里 24 张卡会全部渲染成灰色「暂无数据」。
  const [loadingMetrics, setLoading] = useState(true);

  const metricIds = useMemo(() => collectDashboardMetricIds(config), [config]);
  const queryKey = `${scopeGeneration}:${dashboardRange}`;
  const batch = ready && batchState?.queryKey === queryKey ? batchState.results : EMPTY_BATCH;
  const loading = loadingMetrics || (ready && queryKey !== batchState?.queryKey);
  const demoWindow = ['7d', '30d', '90d'].includes(dashboardRange);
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

  // B11：切换范围立即清空旧卡片与错误，加载期间零旧数据闪回
  useEffect(() => {
    setBatchState(null);
    setClockSkewRejectionCount(null);
    setError(null);
  }, [scopeGeneration]);

  const loadMetrics = useCallback(async () => {
    // L8 §N.10.1 规则1/4 + B03/B16：范围未就绪/零授权/选中失效/跨页不匹配时停业务查询并给受控提示。
    if (!ready) {
      batchAbortRef.current?.abort();
      setScopeHint(mode === 'none'
        ? '尚未获系统授权，无法查询本页数据；请联系管理员开通系统范围。'
        : mode === 'selection-required'
          ? (selectionInvalidReason === 'OPERATION_SCOPE_MISMATCH'
            ? '当前选中的系统包含本页无权访问的范围，请在顶栏重新选择系统范围。'
            : selectionInvalidReason === 'EMPTY_ROLLUP'
              ? '当前没有计入默认汇总的系统，请在顶栏显式选择要查看的系统。'
              : '当前选中的系统已不在授权范围内，请在顶栏重新选择系统范围。')
          : '系统范围尚未就绪，暂不发起业务查询。');
      setBatchState(null);
      setLoading(false);
      return;
    }
    setScopeHint(null);
    batchAbortRef.current?.abort();
    const controller = new AbortController();
    batchAbortRef.current = controller;
    setLoading(true);
    try {
      const range = rangeToQuery(dashboardRange);
      // L8 §N.10.1 规则2/5 + B11/B12：支持 all/single/subset + applied_systems 与修订号校验。
      const batchP = metricIds.length
        ? fetchWithScopeValidation(
          () => fetchMetricBatch({
            metricIds,
            ...range,
            ...scopeParams,
            ...(validateScope ? { includeMeta: true } : {}),
            signal: controller.signal,
          }),
          {
            expectedSystems,
            expectedAccessRevision,
            expectedRollupRevision,
            refreshScope: scope.refreshScope,
            validate: validateScope,
            isCurrent: () => !controller.signal.aborted && isCurrent(scopeGeneration),
          },
        ).then((result) => (validateScope ? result.data : result))
        : Promise.resolve({});
      const [batchResult, skewResult] = await Promise.allSettled([
        batchP,
        fetchClockSkewRejections({
          ...scopeParams,
          signal: controller.signal,
        }),
      ]);
      if (controller.signal.aborted || !isCurrent(scopeGeneration)) return; // 旧代在途响应不落地
      const errors = [];
      if (batchResult.status === 'fulfilled') {
        setBatchState({ queryKey, results: withQuerySystemKey(batchResult.value || EMPTY_BATCH, systemKey) });
      } else {
        if (batchResult.reason?.name === 'AbortError') return;
        const unavailable = Object.fromEntries(metricIds.map((metricId) => [metricId, { status: 'UNAVAILABLE' }]));
        setBatchState({ queryKey, results: unavailable });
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
      if (!controller.signal.aborted && isCurrent(scopeGeneration)) setLoading(false);
    }
    // scopeGeneration 进依赖：generation 变化（切系统/切账户/授权变更）强制重取。
    // scope 只为取 refreshScope（useCallback 稳定），不整体入依赖以免引用漂移。
  }, [metricIds, dashboardRange, queryKey, ready, mode, systemKey, scopeParams, scopeGeneration, validateScope, expectedSystems, expectedAccessRevision, expectedRollupRevision, selectionInvalidReason, scope.refreshScope, isCurrent]);

  useEffect(() => {
    loadMetrics();
  }, [loadMetrics]);
  useGlobalRefresh(loadMetrics);

  const samples = useMemo(() => buildSamples(batch, null, catalog), [batch, catalog]);
  const showDiagnostics = useObsDisplayOption('showDiagnostics');
  const diagnosis = useMemo(() => buildDiagnosisInsight({
    config,
    samples,
    catalogEntries: catalog,
    windowLabel: WINDOW_LABEL[dashboardRange],
  }), [config, samples, catalog, dashboardRange, locale]);

  if (!config) {
    return (
      <div style={{ textAlign: 'center', padding: '80px 20px', color: 'rgba(0,0,0,.25)', fontSize: 14 }}>
        {error ? phrase('数据加载失败，正在重试… {0}', [error]) : phrase('正在加载展示配置…')}
      </div>
    );
  }

  const zones = config?.dashboard?.zones || [];
  const letters = visibleLetters(zones);
  const appliedScopeLabel = useMemo(() => {
    if (!ready || scope?.isLegacy || !Array.isArray(expectedSystems) || expectedSystems.length === 0) {
      return null;
    }
    const displays = scope?.systemDisplays || {};
    const names = expectedSystems.map((key) => displays[key] || key);
    if (names.length <= 2) return names.join(' + ');
    return `${names.slice(0, 2).join(' + ')} +${names.length - 2}`;
  }, [ready, scope?.isLegacy, scope?.systemDisplays, expectedSystems]);

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 20 }}>
      {error && (
        <div style={{
          padding: 10, background: '#fff2f0', border: '1px solid #ffccc7',
          borderRadius: 6, color: '#ff4d4f', fontSize: 12,
        }}>
          {phrase('后端数据加载失败，请检查后端服务 — ')}{phrase(error)}
        </div>
      )}
      {scopeHint && (
        <div style={{
          padding: 10, background: '#fff7e6', border: '1px solid #ffd591',
          borderRadius: 6, color: '#fa8c16', fontSize: 12,
        }}>
          {phrase(scopeHint)}
        </div>
      )}
      {zones.filter(isDashboardZoneVisible).map((zone) => {
        if (zone.kind === 'diagnosis') {
          if (!showDiagnostics && (loading || diagnosis.severity === 'UNKNOWN')) return null;
          /* ★ 落定信号必须由父级传入（2026-09-18）：`diagnosis` 是 `useMemo` 的产物，
             首屏（数据未到）就是一个非 null 对象 ⇒ 子组件无法靠 `insight == null`
             判断"数据到没到"，会把加载中误读成"确实没有行"。
             `loading` 在 `fetchMetricBatch` 前后翻转，才是真正的落定边界。 */
          return <DiagnosisInsightStrip key={zone.id} insight={diagnosis} loading={loading} title={dashboardZoneName(zone)} />;
        }
        return (
          <div key={zone.id}>
            <div style={sectionHeaderStyle(zone.color || '#1677ff')}>
              {letters[zone.id] && <ZoneBadge letter={letters[zone.id]} color={zone.color || '#1677ff'} />}
              {dashboardZoneName(zone)}
            </div>
            <div style={metricGridStyle}>
              {(zone.cards || []).map((card) => {
                const evaluated = evaluateCard(card, samples, windowSeconds, { loading });
                const presented = presentDashboardCard(card, evaluated, catalog);
                const primaryId = resolveDashboardMetricId(card.primary?.expr);
                const entry = catalogById.get(primaryId) || catalogById.get(card.primary?.expr);
                const primarySample = primaryId ? samples[primaryId] : null;
                const nonFullGoverned = Boolean(primarySample?.serverGoverned && primarySample.coverage !== 'FULL');
                const sparkData = nonFullGoverned ? [] : sparkDisplaySeries(card.primary?.expr, batch[primaryId], entry);
                // 与主数值同源：presented.empty 为真时不给 delta（否则会用 toMetricView 的
                // 混算口径标出一个主数值根本没给出的变化率，见 dashboardSpark.presentDashboardDelta）
                const change = presentDashboardDelta(sparkData, entry, { empty: presented.empty });
                const sourceStatus = evaluated.status || (evaluated.value == null ? 'NO_DATA' : 'FRESH');
                const sourceStatusLabel = demoWindow ? DEMO_SOURCE_LABEL[sourceStatus] : null;
                const isLatencySampleCard = !demoWindow && ['RUN-004', 'RUN-005'].includes(primaryId);
                const sourceUpdatedAt = demoWindow && !presented.empty && batch[primaryId]?.sourceUpdatedAt;
                const coverageEmptyText = primarySample?.coverage === 'PARTIAL' || primarySample?.coverage === 'SPLIT_ONLY'
                  ? '—'
                  : emptyTextForStatus(evaluated.status, evaluated.error);
                const coverageFooter = primarySample?.serverGoverned ? (
                  <CrossSystemCoverageBadge
                    reduction={primarySample}
                    entry={entry}
                    totalSystems={expectedSystems.length}
                    systemDisplays={scope?.systemDisplays}
                    compact
                  />
                ) : null;
                return (
                  <MetricCard
                    key={card.id}
                    label={presented.title}
                    primaryLabel={presented.primaryLabel}
                    scopeTag={appliedScopeLabel}
                    title={presented.hint}
                    value={presented.value}
                    unit={presented.unit}
                    subLines={presented.subLines}
                    sourceUpdate={sourceUpdatedAt ? <MetricSourceUpdate timestamp={sourceUpdatedAt} /> : null}
                    coverageFooter={coverageFooter}
                    sparkData={sparkData}
                    sparkColor={zone.color || '#1677ff'}
                    delta={change.text}
                    deltaUp={change.deltaUp}
                    deltaNote={change.text ? change.note : null}
                    clockSkewRejectionCount={isLatencySampleCard ? clockSkewRejectionCount : null}
                    sourceStatus={sourceStatus}
                    sourceStatusLabel={sourceStatusLabel ? phrase(sourceStatusLabel) : undefined}
                    empty={presented.empty}
                    // 只有该卡自身被判 LOADING 时才进骨架态；全局刷新期间已显示的值不动
                    loading={evaluated.status === 'LOADING'}
                    emptyText={coverageEmptyText}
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
  if (status === 'LOADING') return phrase('加载中…');
  if (status === 'WAITING_EXTERNAL') return phrase('需外部输入');
  if (status === 'WAITING_EVALUATION') return phrase('待评测');
  if (status === 'WAITING_SOURCE') return phrase('待数据源');
  if (status === 'NO_DATA' || status === 'EMPTY') return phrase('暂无数据');
  if (status === 'UNAVAILABLE') return phrase('查询不可用');
  return error ? phrase('待数据') : phrase('暂无');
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
