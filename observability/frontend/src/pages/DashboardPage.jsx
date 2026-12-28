import { phrase } from '../i18n/phrases';
import { useI18n } from '../i18n/I18nProvider';
import { dashboardZoneName } from '../i18n/metricPresentation';
import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import Alert from 'antd/es/alert';
import Button from 'antd/es/button';
import Space from 'antd/es/space';
import Tag from 'antd/es/tag';
import MetricCard from '../components/MetricCard';
import MetricSourceUpdate from '../components/MetricSourceUpdate';
import CrossSystemCoverageBadge from '../components/metrics/CrossSystemCoverageBadge';
import ZoneBadge from '../components/dashboard/ZoneBadge';
import useObsDisplayOption from '../hooks/useObsDisplayOption';
import DiagnosisInsightStrip from '../components/dashboard/DiagnosisInsightStrip';
import { fetchClockSkewRejections, fetchMetricBatch, fetchMetricCatalog } from '../api/client';
import { fetchEffectiveDashboard } from '../api/dashboardTemplates';
import { useOptionalAuth } from '../security/AuthContext';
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

const GENERIC_FALLBACK_DASHBOARD = Object.freeze({
  zones: [
    {
      id: 'generic-core',
      kind: 'kpi',
      name: '通用运行概览',
      nameI18n: { 'zh-CN': '通用运行概览', 'en-US': 'Generic Overview' },
      color: '#1677ff',
      hidden: false,
      cards: [
        { id: 'generic-requests', title: '接口总请求量', primary: { expr: 'REL-016' }, secondary: [] },
        { id: 'generic-uv', title: '活跃用户数 UV', primary: { expr: 'USG-001' }, secondary: [] },
      ],
    },
  ],
});

function bindingSourceLabel(sourceKind, isEn) {
  const key = String(sourceKind || '').toUpperCase();
  if (key === 'USER_OVERRIDE' || key === 'USER' || key === 'USER_BINDING') return isEn ? 'User override' : '用户指定';
  if (key === 'ROLE_DEFAULT' || key === 'ROLE' || key === 'ROLE_BINDING') return isEn ? 'Role default' : '角色默认';
  if (key === 'CONFLICT_FALLBACK' || key === 'ROLE_PRIORITY_CONFLICT') return isEn ? 'Conflict fallback' : '冲突回退';
  if (key === 'DISABLED_FALLBACK' || key === 'DEACTIVATED_FALLBACK') return isEn ? 'Disabled fallback' : '停用回退';
  if (key === 'SAFE_EMPTY_FALLBACK') return isEn ? 'Safe empty fallback' : '安全空布局';
  return isEn ? 'System default' : '系统默认';
}

function bindingSourceColor(sourceKind) {
  const key = String(sourceKind || '').toUpperCase();
  if (key === 'USER_OVERRIDE' || key === 'USER' || key === 'USER_BINDING') return 'purple';
  if (key === 'ROLE_DEFAULT' || key === 'ROLE' || key === 'ROLE_BINDING') return 'blue';
  if (key === 'CONFLICT_FALLBACK' || key === 'ROLE_PRIORITY_CONFLICT' || key === 'DISABLED_FALLBACK' || key === 'DEACTIVATED_FALLBACK') return 'orange';
  if (key === 'SAFE_EMPTY_FALLBACK') return 'red';
  return 'default';
}

function fallbackAlertCopy(fallbackReason, adminWarning, isEn) {
  const reason = String(fallbackReason || '').toUpperCase();
  if (reason === 'SAFE_EMPTY_FALLBACK' || reason === 'DEFAULT_CORRUPTED') {
    return {
      type: 'error',
      title: isEn
        ? 'Default dashboard template is corrupted — showing safe empty layout'
        : '默认驾驶舱模板异常，已启用安全空布局',
      description: adminWarning || (isEn
        ? 'No other user view is borrowed. Please ask an administrator to repair or rollback the default template.'
        : '系统已隔离损坏配置且不会借用他人视图，请联系管理员修复或回滚默认模板。'),
    };
  }
  if (reason === 'ROLE_PRIORITY_CONFLICT' || reason === 'CONFLICT_FALLBACK') {
    return {
      type: 'warning',
      title: isEn
        ? 'Role template priority conflict — fell back to default template'
        : '角色模板优先级冲突，已回退至系统默认模板',
      description: adminWarning || (isEn
        ? 'Multiple roles share the same highest priority with different templates. Contact an administrator to adjust role binding priorities.'
        : '多个同最高优先级角色绑定了不同模板，系统已自动回退至默认模板，请管理员调整角色优先级。'),
    };
  }
  if (reason === 'TEMPLATE_DISABLED' || reason === 'DISABLED_FALLBACK' || reason === 'DEACTIVATED_FALLBACK') {
    return {
      type: 'warning',
      title: isEn
        ? 'Assigned template was disabled — fell back to default template'
        : '原绑定模板已停用，已自动回退至系统默认模板',
      description: adminWarning || (isEn
        ? 'The previously assigned template is disabled. Contact an administrator if a new template should be assigned.'
        : '原分配的驾驶舱模板已被停用，当前展示系统默认模板。'),
    };
  }
  if (adminWarning || fallbackReason) {
    return {
      type: 'warning',
      title: isEn ? 'Dashboard template fallback notice' : '驾驶舱模板回退提示',
      description: adminWarning || String(fallbackReason),
    };
  }
  return null;
}

function DashboardPage() {
  const { locale } = useI18n();
  const isEn = locale === 'en-US';
  const auth = useOptionalAuth();
  const { config } = useDisplayConfig();
  const dashboardRange = useMetricDisplayRange();
  const canReadDashboard = auth?.hasPermission ? auth.hasPermission('OBS_DASHBOARD_READ') : true;
  const canReadMetrics = auth?.hasPermission ? auth.hasPermission('OBS_METRICS_READ') : true;

  const {
    ready, mode, systemKey, scopeParams, scopeGeneration, validateScope,
    expectedSystems, expectedAccessRevision, expectedRollupRevision,
    selectionInvalidReason, allowedSystemsForPage, scope, isCurrent,
  } = useScopedQuery({ requiredPermissions: ['OBS_DASHBOARD_READ', 'OBS_METRICS_READ'] });

  const [effectiveState, setEffectiveState] = useState({ data: null, loading: false, error: null });
  const [temporaryGenericView, setTemporaryGenericView] = useState(false);
  const [batchState, setBatchState] = useState(null);
  const [catalog, setCatalog] = useState([]);
  const [clockSkewRejectionCount, setClockSkewRejectionCount] = useState(null);
  const [error, setError] = useState(null);
  /** L8 范围门提示（与后端 fetch 错误分横幅呈现，不混同为故障） */
  const [scopeHint, setScopeHint] = useState(null);
  const batchAbortRef = useRef(null);
  const effectiveAbortRef = useRef(null);
  // Share only the catalog promise within this mount, never metric data across scopes.
  const catalogRequest = useRef(null);
  // ★ 加载态初值必须是 true（0915 空态误导修复）：
  //   组件一挂载就要开始渲染，而 batch 至少要到下一帧才回来。
  //   没有这个标志时，首屏 ~400ms 里 24 张卡会全部渲染成灰色「暂无数据」。
  const [loadingMetrics, setLoading] = useState(true);

  const effectiveDashboard = effectiveState.data;
  const pageCompatible = effectiveDashboard ? effectiveDashboard.pageCompatible !== false : true;
  const isSafeEmpty = String(effectiveDashboard?.fallbackReason || '').toUpperCase() === 'SAFE_EMPTY_FALLBACK'
    || String(effectiveDashboard?.bindingSourceKind || '').toUpperCase() === 'SAFE_EMPTY_FALLBACK';

  // Resolve the active layout:
  // 1. Temporary generic view (in-memory only, never modifies scope/preference)
  // 2. Effective dashboard from /api/v1/dashboard/effective (works even without OBS_DISPLAY_CONFIG_READ — D12)
  // 3. Fallback to global DisplayConfigContext config (legacy compatibility)
  const activeConfig = useMemo(() => {
    if (temporaryGenericView) {
      return {
        ...(config || {}),
        dashboard: config?.dashboard?.zones?.length ? config.dashboard : GENERIC_FALLBACK_DASHBOARD,
      };
    }
    if (effectiveDashboard) {
      return {
        ...(config || {}),
        dashboard: effectiveDashboard.dashboard || { zones: [] },
      };
    }
    return config;
  }, [temporaryGenericView, effectiveDashboard, config]);

  const metricIds = useMemo(() => {
    if (!pageCompatible && !temporaryGenericView) return [];
    return collectDashboardMetricIds(activeConfig);
  }, [activeConfig, pageCompatible, temporaryGenericView]);

  const queryKey = `${scopeGeneration}:${dashboardRange}:${effectiveDashboard?.templateCode || 'legacy'}:${temporaryGenericView ? 'generic' : 'tpl'}`;
  const batch = ready && batchState?.queryKey === queryKey ? batchState.results : EMPTY_BATCH;
  const loading = loadingMetrics || (ready && canReadMetrics && metricIds.length > 0 && queryKey !== batchState?.queryKey);
  const demoWindow = ['7d', '30d', '90d'].includes(dashboardRange);
  const windowSeconds = windowSecondsForRange(dashboardRange);
  const catalogById = useMemo(
    () => new Map((catalog || []).filter((entry) => entry?.metricId).map((entry) => [entry.metricId, entry])),
    [catalog],
  );

  useEffect(() => {
    let active = true;
    catalogRequest.current ??= fetchMetricCatalog({ includeLow: true });
    catalogRequest.current
      .then((payload) => {
        if (!active) return;
        setCatalog(Array.isArray(payload) ? payload : (payload?.metrics || []));
      })
      .catch(() => {
        if (active) setError('指标目录加载失败，卡片将按原始样本展示。');
      });
    return () => { active = false; };
  }, []);

  // B11：切换范围立即清空旧卡片、旧有效模板状态与临时通用布局标记，加载期间零旧数据闪回
  useEffect(() => {
    setBatchState(null);
    setClockSkewRejectionCount(null);
    setError(null);
    setTemporaryGenericView(false);
  }, [scopeGeneration]);

  // Fetch /api/v1/dashboard/effective gated ONLY on OBS_DASHBOARD_READ (D12)
  const loadEffectiveDashboard = useCallback(async () => {
    if (!canReadDashboard) return;
    if (!ready && !scope?.isLegacy) return;
    effectiveAbortRef.current?.abort();
    const controller = new AbortController();
    effectiveAbortRef.current = controller;
    setEffectiveState((prev) => ({ ...prev, loading: true, error: null }));
    try {
      const payload = await fetchEffectiveDashboard({
        ...scopeParams,
        signal: controller.signal,
      });
      if (controller.signal.aborted || !isCurrent(scopeGeneration)) return;
      if (payload && typeof payload === 'object' && (payload.dashboard || payload.templateId != null || payload.templateCode || payload.fallbackReason)) {
        setEffectiveState({ data: payload, loading: false, error: null });
      } else {
        setEffectiveState({ data: null, loading: false, error: null });
      }
    } catch (err) {
      if (controller.signal.aborted || err?.name === 'AbortError' || !isCurrent(scopeGeneration)) return;
      // If legacy DisplayConfigContext already has config, fall back cleanly without breaking legacy pages/tests.
      setEffectiveState((prev) => ({
        data: prev.data && isCurrent(scopeGeneration) ? prev.data : null,
        loading: false,
        error: err?.message || 'Failed to load effective dashboard',
      }));
    }
  }, [canReadDashboard, ready, scope?.isLegacy, scopeParams, scopeGeneration, isCurrent]);

  useEffect(() => {
    loadEffectiveDashboard();
    return () => { effectiveAbortRef.current?.abort(); };
  }, [loadEffectiveDashboard]);

  const loadMetrics = useCallback(async () => {
    // D12: 缺少指标读取权限时禁止发起业务指标查询，仅展示已授权布局骨架/提示
    if (!canReadMetrics) {
      batchAbortRef.current?.abort();
      setBatchState(null);
      setLoading(false);
      return;
    }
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
    if (!metricIds.length) {
      setScopeHint(null);
      setBatchState({ queryKey, results: EMPTY_BATCH });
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
      const batchP = fetchWithScopeValidation(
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
      ).then((result) => (validateScope ? result.data : result));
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
  }, [canReadMetrics, metricIds, dashboardRange, queryKey, ready, mode, systemKey, scopeParams, scopeGeneration, validateScope, expectedSystems, expectedAccessRevision, expectedRollupRevision, selectionInvalidReason, scope.refreshScope, isCurrent]);

  useEffect(() => {
    loadMetrics();
  }, [loadMetrics]);
  useGlobalRefresh(useCallback(() => {
    loadEffectiveDashboard();
    loadMetrics();
  }, [loadEffectiveDashboard, loadMetrics]));

  const samples = useMemo(() => buildSamples(batch, null, catalog), [batch, catalog]);
  const showDiagnostics = useObsDisplayOption('showDiagnostics');
  const cardApplicabilityMap = (!temporaryGenericView && effectiveDashboard?.cardApplicability)
    ? effectiveDashboard.cardApplicability
    : {};
  const diagnosis = useMemo(() => buildDiagnosisInsight({
    config: activeConfig,
    samples,
    catalogEntries: catalog,
    windowLabel: WINDOW_LABEL[dashboardRange],
    cardApplicabilityMap,
  }), [activeConfig, samples, catalog, dashboardRange, locale, cardApplicabilityMap]);

  const appliedSystems = useMemo(() => {
    if (Array.isArray(effectiveDashboard?.appliedSystems) && effectiveDashboard.appliedSystems.length > 0) {
      return effectiveDashboard.appliedSystems;
    }
    if (ready && !scope?.isLegacy && Array.isArray(expectedSystems) && expectedSystems.length > 0) {
      return expectedSystems;
    }
    return [];
  }, [effectiveDashboard?.appliedSystems, ready, scope?.isLegacy, expectedSystems]);

  const appliedScopeLabel = useMemo(() => {
    if (appliedSystems.length === 0) return null;
    const displays = scope?.systemDisplays || {};
    const names = appliedSystems.map((key) => displays[key] || key);
    if (names.length <= 2) return names.join(' + ');
    return `${names.slice(0, 2).join(' + ')} +${names.length - 2}`;
  }, [appliedSystems, scope?.systemDisplays]);

  const headerScopeSummary = useMemo(() => {
    if (appliedSystems.length === 0) return null;
    if (mode === 'all') {
      return isEn
        ? `All · ${appliedSystems.length} systems`
        : `全部 · ${appliedSystems.length} 个系统`;
    }
    return appliedScopeLabel;
  }, [appliedSystems, mode, isEn, appliedScopeLabel]);

  const authorizedSystemSet = useMemo(() => {
    const allowed = Array.isArray(allowedSystemsForPage) && allowedSystemsForPage.length > 0
      ? allowedSystemsForPage
      : (Array.isArray(scope?.readableSystemKeys) ? scope.readableSystemKeys : []);
    return new Set(allowed);
  }, [allowedSystemsForPage, scope?.readableSystemKeys]);

  const handleNarrowToCompatibleSystems = useCallback((compatibleSystems) => {
    if (!Array.isArray(compatibleSystems) || compatibleSystems.length === 0) return;
    const allowed = authorizedSystemSet.size > 0
      ? compatibleSystems.filter((key) => authorizedSystemSet.has(key))
      : compatibleSystems;
    if (allowed.length === 0) return;
    if (allowed.length === 1 && typeof scope?.selectSystem === 'function') {
      scope.selectSystem(allowed[0]);
    } else if (allowed.length > 1) {
      if (typeof scope?.selectSubset === 'function') {
        scope.selectSubset(allowed);
      } else if (typeof scope?.selectSystems === 'function') {
        scope.selectSystems(allowed);
      }
    }
  }, [authorizedSystemSet, scope]);

  if (mode === 'none') {
    return (
      <div style={{ padding: '48px 24px', maxWidth: 680, margin: '0 auto' }} data-testid="dashboard-no-system-scope">
        <Alert
          type="warning"
          showIcon
          message={isEn ? 'No authorized business systems' : '当前账号尚未获系统授权'}
          description={isEn
            ? 'Your account does not have access to any business systems for the dashboard. Contact an administrator to grant role or system access.'
            : '您当前没有任何可访问的业务系统，服务端已拒绝数据查询（查询次数为 0）。请联系安全管理员在角色权限管理中为您的账号配置业务系统授权。'}
        />
      </div>
    );
  }

  if (!activeConfig) {
    return (
      <div style={{ textAlign: 'center', padding: '80px 20px', color: 'rgba(0,0,0,.25)', fontSize: 14 }}>
        {(error || (!scope?.isLegacy && effectiveState.error))
          ? phrase('数据加载失败，正在重试… {0}', [error || effectiveState.error])
          : phrase('正在加载展示配置…')}
      </div>
    );
  }

  const zones = activeConfig?.dashboard?.zones || [];
  const letters = visibleLetters(zones);
  const templateDisplayName = effectiveDashboard
    ? (isEn
      ? (effectiveDashboard.nameEn || effectiveDashboard.nameZh || effectiveDashboard.templateCode || 'default')
      : (effectiveDashboard.nameZh || effectiveDashboard.nameEn || effectiveDashboard.templateCode || 'default'))
    : null;
  const fallbackAlert = effectiveDashboard
    ? fallbackAlertCopy(effectiveDashboard.fallbackReason, effectiveDashboard.adminWarning, isEn)
    : null;

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 20 }}>
      {/* Template Header Strip (read-only for ordinary users — zero edit/switch controls, D05) */}
      {effectiveDashboard && (
        <div
          data-testid="dashboard-template-header"
          style={{
            display: 'flex',
            flexWrap: 'wrap',
            alignItems: 'center',
            justifyContent: 'space-between',
            gap: 10,
            padding: '8px 14px',
            background: '#fff',
            border: '1px solid #f0f0f0',
            borderRadius: 8,
            fontSize: 12,
          }}
        >
          <Space size={8} wrap>
            <strong data-testid="template-active-name" style={{ fontSize: 13, color: 'rgba(0,0,0,.85)' }}>
              {templateDisplayName}
            </strong>
            {effectiveDashboard.publishedVersion != null && (
              <Tag data-testid="template-active-version" style={{ margin: 0 }}>
                v{effectiveDashboard.publishedVersion}
              </Tag>
            )}
            <Tag
              data-testid="template-binding-source"
              color={bindingSourceColor(effectiveDashboard.bindingSourceKind)}
              style={{ margin: 0 }}
            >
              {bindingSourceLabel(effectiveDashboard.bindingSourceKind, isEn)}
            </Tag>
            {effectiveDashboard.bindingSourceDetail && (
              <span style={{ color: 'rgba(0,0,0,.45)' }}>
                {effectiveDashboard.bindingSourceDetail}
              </span>
            )}
          </Space>
          {headerScopeSummary && (
            <span
              data-testid="template-applied-scope"
              style={{
                padding: '2px 8px',
                borderRadius: 999,
                background: '#f5f5f5',
                border: '1px solid #e8e8e8',
                color: 'rgba(0,0,0,.65)',
              }}
            >
              {headerScopeSummary}
            </span>
          )}
        </div>
      )}

      {/* Fallback / Admin Warning Banner (D02, D03) */}
      {fallbackAlert && (
        <Alert
          data-testid="template-fallback-alert"
          role="alert"
          type={fallbackAlert.type}
          showIcon
          message={fallbackAlert.title}
          description={fallbackAlert.description}
        />
      )}

      {/* Missing OBS_METRICS_READ hint (D12) */}
      {!canReadMetrics && (
        <Alert
          data-testid="dashboard-no-metrics-permission-alert"
          role="alert"
          type="warning"
          showIcon
          message={isEn
            ? 'Metric read permission (OBS_METRICS_READ) is required to query metric values.'
            : '缺少指标读取权限（OBS_METRICS_READ），当前仅展示已发布布局结构，不发起指标查询。'}
        />
      )}

      {/* Temporary generic layout banner (D08) */}
      {temporaryGenericView && (
        <Alert
          data-testid="temporary-generic-banner"
          type="info"
          showIcon
          message={isEn
            ? 'Viewing generic layout temporarily (your selected systems and template preference are unchanged)'
            : '当前正在临时查看通用布局（未修改您的查询范围或模板偏好）'}
          action={(
            <Button
              size="small"
              data-testid="exit-generic-layout-btn"
              onClick={() => setTemporaryGenericView(false)}
            >
              {isEn ? 'Return to assigned template' : '返回分配模板'}
            </Button>
          )}
        />
      )}

      {/* Page-level capability incompatibility (D08) */}
      {!pageCompatible && !temporaryGenericView && (
        <Alert
          data-testid="template-page-incompatible-alert"
          role="alert"
          type="warning"
          showIcon
          message={isEn
            ? 'Selected scope is incompatible with this dashboard template\'s required capabilities'
            : '当前选择范围不适用于该驾驶舱模板的必选能力'}
          description={(
            <div style={{ display: 'grid', gap: 6 }}>
              {effectiveDashboard?.pageIncompatibilityReason && (
                <div>{effectiveDashboard.pageIncompatibilityReason}</div>
              )}
              {Array.isArray(effectiveDashboard?.requiredCapabilities) && effectiveDashboard.requiredCapabilities.length > 0 && (
                <div>
                  {isEn ? 'Required capabilities: ' : '模板必选能力：'}
                  {effectiveDashboard.requiredCapabilities.join(', ')}
                </div>
              )}
            </div>
          )}
          action={(
            <Button
              size="small"
              type="primary"
              data-testid="view-generic-layout-btn"
              onClick={() => setTemporaryGenericView(true)}
            >
              {isEn ? 'View generic layout temporarily' : '临时查看通用布局'}
            </Button>
          )}
        />
      )}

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

      {/* Safe empty layout explicit placeholder (D03) */}
      {isSafeEmpty && zones.length === 0 && (
        <div
          data-testid="dashboard-safe-empty-layout"
          style={{
            padding: '48px 24px',
            textAlign: 'center',
            background: '#fff',
            border: '1px dashed #d9d9d9',
            borderRadius: 8,
            color: 'rgba(0,0,0,.45)',
            fontSize: 13,
          }}
        >
          {isEn
            ? 'Safe empty layout active. Contact an administrator to restore the default template.'
            : '已启用安全空布局，请联系管理员修复或回滚默认驾驶舱模板。'}
        </div>
      )}

      {(pageCompatible || temporaryGenericView) && zones.filter(isDashboardZoneVisible).map((zone) => {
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
                const applicability = cardApplicabilityMap[card.id] || null;
                const appStatus = String(applicability?.status || '').toUpperCase();
                const isTotalDisabled = applicability?.totalEnabled === false;
                const isPartialCompatible = appStatus === 'PARTIAL_COMPATIBLE';
                const isCardIncompatible = appStatus === 'INCOMPATIBLE'
                  || appStatus === 'NOT_APPLICABLE'
                  || appStatus === 'UNKNOWN_CAPABILITY';
                const suppressFullTotal = isCardIncompatible || isPartialCompatible || isTotalDisabled;

                const evaluated = suppressFullTotal
                  ? { value: null, status: appStatus || 'PARTIAL_COMPATIBLE', secondary: [] }
                  : evaluateCard(card, samples, windowSeconds, { loading });
                const presented = presentDashboardCard(card, evaluated, catalog);
                const primaryId = resolveDashboardMetricId(card.primary?.expr);
                const entry = catalogById.get(primaryId) || catalogById.get(card.primary?.expr);
                const primarySample = primaryId ? samples[primaryId] : null;
                const nonFullGoverned = Boolean(primarySample?.serverGoverned && primarySample.coverage !== 'FULL');
                const sparkData = (suppressFullTotal || nonFullGoverned)
                  ? []
                  : sparkDisplaySeries(card.primary?.expr, batch[primaryId], entry);
                // 与主数值同源：presented.empty 为真或模板禁用完整合计时不给 delta
                const change = presentDashboardDelta(sparkData, entry, { empty: suppressFullTotal || presented.empty });
                const sourceStatus = suppressFullTotal
                  ? undefined
                  : (evaluated.status || (evaluated.value == null ? 'NO_DATA' : 'FRESH'));
                const sourceStatusLabel = demoWindow && sourceStatus ? DEMO_SOURCE_LABEL[sourceStatus] : null;
                const isLatencySampleCard = !demoWindow && !suppressFullTotal && ['RUN-004', 'RUN-005'].includes(primaryId);
                const sourceUpdatedAt = demoWindow && !presented.empty && !suppressFullTotal && batch[primaryId]?.sourceUpdatedAt;
                const coverageEmptyText = suppressFullTotal
                  ? '—'
                  : (primarySample?.coverage === 'PARTIAL' || primarySample?.coverage === 'SPLIT_ONLY'
                    ? '—'
                    : emptyTextForStatus(evaluated.status, evaluated.error));
                const coverageFooter = (!suppressFullTotal && primarySample?.serverGoverned) ? (
                  <CrossSystemCoverageBadge
                    reduction={primarySample}
                    entry={entry}
                    totalSystems={expectedSystems.length}
                    systemDisplays={scope?.systemDisplays}
                    compact
                  />
                ) : null;

                const compatibleAuthorized = Array.isArray(applicability?.compatibleSystems)
                  ? applicability.compatibleSystems.filter((key) => (
                    authorizedSystemSet.size === 0 || authorizedSystemSet.has(key)
                  ))
                  : [];
                const incompatibleSystems = Array.isArray(applicability?.incompatibleSystems)
                  ? applicability.incompatibleSystems
                  : [];
                const unknownSystems = Array.isArray(applicability?.unknownSystems)
                  ? applicability.unknownSystems
                  : [];
                const displays = scope?.systemDisplays || {};
                const totalSelectedCount = appliedSystems.length || expectedSystems.length || 0;
                const compatiblePerSystemRows = (isPartialCompatible || (isTotalDisabled && !isCardIncompatible))
                  ? compatibleAuthorized
                    .map((key) => {
                      const stats = primarySample?.perSystemValues?.[key] || batch[primaryId]?.perSystemValues?.[key];
                      const val = stats?.value;
                      return (val != null && Number.isFinite(Number(val)))
                        ? { key, name: displays[key] || key, value: Number(val) }
                        : null;
                    })
                    .filter(Boolean)
                  : [];

                const applicabilityBanner = suppressFullTotal ? (
                  <div
                    data-testid={`card-applicability-${card.id}`}
                    data-applicability-status={appStatus || 'TOTAL_DISABLED'}
                    data-total-enabled={String(!suppressFullTotal)}
                    style={{
                      marginTop: 4,
                      padding: '6px 8px',
                      borderRadius: 6,
                      background: appStatus === 'UNKNOWN_CAPABILITY' ? '#f5f5f5' : '#fff7e6',
                      border: `1px solid ${appStatus === 'UNKNOWN_CAPABILITY' ? '#d9d9d9' : '#ffd591'}`,
                      fontSize: 11,
                      color: appStatus === 'UNKNOWN_CAPABILITY' ? 'rgba(0,0,0,.65)' : '#ad6800',
                      display: 'grid',
                      gap: 4,
                    }}
                  >
                    <strong data-testid={`card-applicability-badge-${card.id}`}>
                      {appStatus === 'UNKNOWN_CAPABILITY'
                        ? (isEn ? 'Unknown capability' : '能力未登记')
                        : (isPartialCompatible || (isTotalDisabled && compatibleAuthorized.length > 0))
                          ? (isEn
                            ? `Partially compatible · Full total disabled (${compatibleAuthorized.length}/${totalSelectedCount})`
                            : `部分系统适用 · 已禁用完整合计 (${compatibleAuthorized.length}/${totalSelectedCount})`)
                          : (isEn ? 'Incompatible with selected systems' : '当前选择包含不适用系统')}
                    </strong>
                    {applicability?.reason && <span>{applicability.reason}</span>}
                    {incompatibleSystems.length > 0 && (
                      <span>
                        {isEn ? 'Not applicable: ' : '不适用系统：'}
                        {incompatibleSystems.map((key) => displays[key] || key).join(' / ')}
                      </span>
                    )}
                    {unknownSystems.length > 0 && (
                      <span>
                        {isEn ? 'Unknown capability: ' : '能力未登记系统：'}
                        {unknownSystems.map((key) => displays[key] || key).join(' / ')}
                      </span>
                    )}
                    {compatiblePerSystemRows.length > 0 && (
                      <div
                        data-testid={`card-compatible-breakdown-${card.id}`}
                        style={{
                          padding: '4px 6px',
                          borderRadius: 4,
                          background: 'rgba(255,255,255,0.8)',
                          border: '1px solid #ffe7ba',
                          display: 'grid',
                          gap: 2,
                        }}
                      >
                        <span style={{ fontWeight: 600 }}>
                          {isEn ? 'Compatible systems only (not full total):' : '适用系统分列（非全量合计）：'}
                        </span>
                        {compatiblePerSystemRows.map((row) => (
                          <div key={row.key} style={{ display: 'flex', justifyContent: 'space-between', gap: 8 }}>
                            <span>{row.name}</span>
                            <span style={{ fontFamily: "'JetBrains Mono', monospace", fontWeight: 600 }}>
                              {row.value}
                            </span>
                          </div>
                        ))}
                      </div>
                    )}
                    {compatibleAuthorized.length > 0 && (
                      <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: 6, flexWrap: 'wrap' }}>
                        <span>
                          {isEn ? 'Compatible: ' : '适用系统：'}
                          {compatibleAuthorized.map((key) => displays[key] || key).join(' / ')}
                        </span>
                        <Button
                          type="link"
                          size="small"
                          data-testid={`card-narrow-scope-${card.id}`}
                          style={{ padding: 0, height: 'auto', fontSize: 11 }}
                          onClick={() => handleNarrowToCompatibleSystems(compatibleAuthorized)}
                        >
                          {isEn ? 'Switch to compatible' : '仅看适用系统'}
                        </Button>
                      </div>
                    )}
                  </div>
                ) : null;

                return (
                  <MetricCard
                    key={card.id}
                    label={presented.title}
                    primaryLabel={presented.primaryLabel}
                    catalogMetricName={presented.hint}
                    scopeTag={appliedScopeLabel}
                    titleReviewWarning={applicability?.titleReviewWarning}
                    applicabilityBanner={applicabilityBanner}
                    title={presented.hint}
                    value={suppressFullTotal ? '-' : presented.value}
                    unit={suppressFullTotal ? '' : presented.unit}
                    subLines={suppressFullTotal ? [] : presented.subLines}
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
                    empty={suppressFullTotal || presented.empty}
                    // 只有该卡自身被判 LOADING 时才进骨架态；全局刷新期间已显示的值不动
                    loading={!suppressFullTotal && evaluated.status === 'LOADING'}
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
