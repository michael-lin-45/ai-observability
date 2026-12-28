import { useI18n } from '../i18n/I18nProvider';
import { phrase } from '../i18n/phrases';
import React, { lazy, Suspense, useState, useCallback, useEffect, useMemo, useRef } from 'react';
import TraceTable from '../components/TraceTable';
import { fetchTraces, fetchTraceDetail } from '../api/client';
import { on, sw } from '../utils/nav';
import { resolveListPage } from '../utils/listQuery';
import { LIST_TIME_RANGE_OPTIONS, resolveTimeRangeFrom } from '../utils/timeRange';
import { EXECUTING_AGENT_OPTIONS } from '../components/agentFilterOptions';
import useGlobalRefresh from '../hooks/useGlobalRefresh';
import { fetchWithScopeValidation, useScopedQuery } from '../hooks/useScopedQuery';
import { normalizeScopeMeta } from '../api/normalizers';
import TraceTransition, { takeTrace, traceKey } from '../components/trace-detail/TraceTransition';
import TraceDrawerLoadBoundary from '../components/trace-detail/TraceDrawerLoadBoundary';

// A closed drawer must not delay the list query behind the three heavy detail views.
const TraceDetailDrawer = lazy(() => import('../components/trace-detail/TraceDetailDrawer'));

function readSessionReturnContext(params) {
  const sessionId = params.get('returnSessionId');
  if (params.get('returnTo') !== 'session' || !sessionId) return null;
  return { sessionId, systemKey: params.get('returnSystemKey'), producer: params.get('returnProducer') };
}

function readExternalReturnPath(params) {
  if (params.get('returnTo') !== 'insight-external') return null;
  const restore = new URLSearchParams({ tab: 'external' });
  const callType = params.get('returnCallType');
  const callPage = params.get('returnCallPage');
  const lang = params.get('returnLang');
  if (['all', 'RAG', 'TOOL', 'SKILL', 'MCP'].includes(callType)) restore.set('callType', callType);
  if (/^[1-9][0-9]*$/.test(callPage ?? '') && Number.isSafeInteger(Number(callPage))) restore.set('callPage', callPage);
  if (['zh-CN', 'en-US'].includes(lang)) restore.set('lang', lang);
  return `/insight?${restore}`;
}

function sessionSourceSystem(context) {
  return context?.sessionId && context.producer ? context.systemKey ?? null : null;
}

function detailSystems(detail) {
  if (Array.isArray(detail?.systemKeys)) return detail.systemKeys;
  return detail?.systemKey ? [detail.systemKey] : [];
}

function isAuthorizedDetail(detail, target, expectedSystems, validateScope) {
  if (!detail || detail.traceId !== target.traceId) return false;
  const systems = detailSystems(detail);
  // A source link requires one system; a session link can open a fully authorized shared Trace.
  return (!target.sourceSystemKey || (systems.length === 1 && systems[0] === target.sourceSystemKey))
    && (!target.sessionSystemKey || systems.includes(target.sessionSystemKey))
    && (!validateScope || (systems.length > 0
      && systems.every((key) => typeof key === 'string' && expectedSystems.includes(key))));
}

/**
 * 链路追踪页 — 列表 + 全屏 TVD 详情抽屉（v2.0 方案B 金融风）
 *
 * 列表：Trace ID · Session ID · User ID · 意图 · Agents · 耗时 · 首响应耗时 · Token · 状态 · 查看详情
 * 抽屉：瀑布分析 / 运行视图 双轨 + Inspector 五页签（详情交互合同见 TVD 规格 §7）
 */
function TraceExplorerPage() {
  useI18n();
  // L8 §N.10.1 规则2/3 + 87 P2：按 OBS_TRACE_READ 解析范围，支持 all/single/subset + 跨页校验
  const {
    ready, mode, systemKey, scopeParams, scopeGeneration, expectedSystems,
    expectedAccessRevision, expectedRollupRevision, selectionInvalidReason,
    validateScope, scope, isCurrent,
  } = useScopedQuery({ permissionCode: 'OBS_TRACE_READ' });
  const [filters, setFilters] = useState({
    userId: '',
    sessionId: '',
    traceId: '',
    intent: '',
    agent: '',
    timeRange: '',
  });
  const [traces, setTraces] = useState([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(null);
  const listAbortRef = useRef(null);
  const listRequestRef = useRef(null);
  /** L8：新代请求开始前先取消旧代在途请求 */
  const beginScopedFetch = useCallback(() => {
    listAbortRef.current?.abort();
    const controller = new AbortController();
    listAbortRef.current = controller;
    return controller;
  }, []);

  // Pagination state
  const [page, setPage] = useState(0);
  const [pageSize] = useState(10);
  const [totalElements, setTotalElements] = useState(0);

  // Modal state
  const [drawerRequested, setDrawerRequested] = useState(false);
  const [detailSnapshot, setDetailSnapshot] = useState(null);
  const detailSnapshotRef = useRef(null);
  const selectedTrace = ready && detailSnapshot && detailSnapshot.generation === scopeGeneration ? detailSnapshot.trace : null;
  const modalVisible = Boolean(selectedTrace);
  const modalVisibleRef = useRef(false);
  modalVisibleRef.current = modalVisible;
  const detailOpenerRef = useRef(null);
  const [detailLoading, setDetailLoading] = useState(false);
  const initialLoadStartedRef = useRef(false);
  const transientTraceRef = useRef(false);
  const returnContextRef = useRef(null);
  const detailAbortRef = useRef(null);
  const detailTargetRef = useRef(null);
  const clearSelectedTrace = useCallback(() => {
    detailSnapshotRef.current = null;
    setDetailSnapshot(null);
  }, []);

  const loadPage = useCallback(async (page, effectiveFilters, controller) => {
    setLoading(true);
    setError(null);
    try {
      const { timeRange, ...restFilters } = effectiveFilters;
      const from = resolveTimeRangeFrom(timeRange);
      const result = await fetchWithScopeValidation(() => fetchTraces({
        ...restFilters,
        ...(from ? { from } : {}),
        page,
        size: pageSize,
        ...scopeParams,
        signal: controller.signal,
        includeMeta: validateScope,
      }), {
        expectedSystems,
        expectedAccessRevision,
        expectedRollupRevision,
        validate: validateScope,
        refreshScope: scope.refreshScope,
        metaOf: (value) => value?.meta ?? normalizeScopeMeta(value),
        isCurrent: () => !controller.signal.aborted && isCurrent(scopeGeneration),
      });
      const data = result?.data ?? result;
      if (controller.signal.aborted || !isCurrent(scopeGeneration)) return;
      if (data) {
        if (Array.isArray(data)) {
          setTraces(data);
          setTotalElements(data.length);
        } else {
          setTraces(data.content || []);
          setTotalElements(data.totalElements || 0);
        }
      } else {
        setTraces([]);
        setTotalElements(0);
      }
      setPage(page);
      return data;
    } catch (err) {
      if (controller.signal.aborted || !isCurrent(scopeGeneration) || err?.name === 'AbortError') return;
      setError(err.message);
      setTraces([]);
      setTotalElements(0);
      return null;
    } finally {
      if (!controller.signal.aborted && isCurrent(scopeGeneration)) setLoading(false);
    }
  }, [pageSize, scopeParams, scopeGeneration, expectedSystems, expectedAccessRevision, expectedRollupRevision, validateScope, scope.refreshScope, isCurrent]);

  const handleSearch = useCallback((pageNum = 0, traceIdOverride = null) => {
    if (!ready) return;
    const page = resolveListPage(pageNum);
    const effectiveFilters = typeof traceIdOverride === 'string'
      ? { ...filters, traceId: traceIdOverride }
      : { ...filters, ...(traceIdOverride || {}) };
    const key = JSON.stringify([scopeGeneration, scopeParams, expectedSystems, expectedAccessRevision, expectedRollupRevision, page, pageSize, effectiveFilters]);
    const active = listRequestRef.current;
    if (active?.key === key && !active.controller.signal.aborted) return active.promise;

    const controller = beginScopedFetch();
    const request = { key, controller };
    request.promise = loadPage(page, effectiveFilters, controller).finally(() => {
      if (listRequestRef.current === request) listRequestRef.current = null;
    });
    listRequestRef.current = request;
    return request.promise;
  }, [ready, filters, scopeGeneration, scopeParams, expectedSystems, expectedAccessRevision, expectedRollupRevision, pageSize, beginScopedFetch, loadPage]);

  // B11：切换范围立即清空旧列表与抽屉状态，加载期间不闪回旧数据
  useEffect(() => {
    setTraces([]);
    setTotalElements(0);
    clearSelectedTrace();
    setError(null);
  }, [scopeGeneration, clearSelectedTrace]);

  useEffect(() => () => {
    listAbortRef.current?.abort();
    detailAbortRef.current?.abort();
    detailTargetRef.current = null;
    detailSnapshotRef.current = null;
    loadedGenerationRef.current = null;
    initialLoadStartedRef.current = false;
  }, [scopeGeneration]);

  // L8：首查与 generation 变化（切系统/切账户/授权变更）驱动的自动加载；
  // 若 URL 带 ?traceId= 则预填筛选并定位该 trace（P0-5 整改）；
  // 若带 #trace=<id> 深链（TVD §7.3），直接落地打开详情抽屉（新页签/分享场景）——深链只属于首查。
  const loadedGenerationRef = useRef(null);
  useEffect(() => {
    setDetailSnapshot((opened) => opened?.generation === scopeGeneration ? opened : null);
    if (!ready) {
      setTraces([]);
      setTotalElements(0);
      clearSelectedTrace();
      setDetailLoading(false);
      setError(mode === 'none'
        ? '尚未获系统授权，链路查询已停用。'
        : mode === 'selection-required'
          ? (selectionInvalidReason === 'OPERATION_SCOPE_MISMATCH'
            ? '当前选中的系统包含本页无权访问的范围，请重新选择系统范围。'
            : selectionInvalidReason === 'EMPTY_ROLLUP'
              ? '当前没有计入默认汇总的系统，请显式选择系统范围。'
              : '当前选中的系统已不在授权范围内，请重新选择系统范围。')
          : '系统范围尚未就绪，链路查询暂未开始。');
      return;
    }
    if (loadedGenerationRef.current === scopeGeneration) return;
    loadedGenerationRef.current = scopeGeneration;
    setDetailLoading(false);
    // React.StrictMode 在开发态会重放挂载 effect。本代已记录不会并发发两次；
    // 真实路由重新挂载时 ref 随页面实例重置，仍会正常重新加载。
    if (initialLoadStartedRef.current) {
      handleSearch(0);
      return;
    }
    initialLoadStartedRef.current = true;

    const hashMatch = window.location.hash.match(/#trace=([^&]+)/);
    const params = new URLSearchParams(window.location.search);
    const qTraceId = params.get('traceId');
    const sourceSystemKey = params.get('systemKey');
    const returnContext = readSessionReturnContext(params);
    const sessionSystemKey = sessionSourceSystem(returnContext);
    // Do not start the list request for an unauthorized source link: its
    // initial setError(null) would erase the detail's controlled denial.
    if ((qTraceId || hashMatch) && validateScope && [sourceSystemKey, sessionSystemKey]
      .some((key) => key && !expectedSystems.includes(key))) {
      setError('链路不存在或无权访问');
      return;
    }
    const qSessionId = params.get('sessionId');
    returnContextRef.current = returnContext;
    if (hashMatch) {
      try { handleViewDetail({ traceId: decodeURIComponent(hashMatch[1]), sourceSystemKey, sessionSystemKey }); }
      catch { setError('链路深链编码无效'); }
      handleSearch(0);
    } else if (qTraceId) {
      transientTraceRef.current = true;
      setFilters((f) => ({ ...f, traceId: qTraceId }));
      // Deep-link navigation must not serialize the list request ahead of the
      // detail request.  The drawer can render as soon as the trace detail is
      // available while the filtered list fills in behind it.
      handleViewDetail({ traceId: qTraceId, sourceSystemKey, sessionSystemKey });
      handleSearch(0, qTraceId);
    } else if (qSessionId) {
      setFilters((f) => ({ ...f, sessionId: qSessionId }));
      handleSearch(0, { sessionId: qSessionId });
    } else {
      handleSearch(0);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [ready, mode, scopeGeneration]);

  const handleViewDetail = useCallback(async (trace, refreshing = false) => {
    if (!ready || !trace?.traceId) return;
    if (!modalVisibleRef.current) detailOpenerRef.current = document.activeElement;
    detailAbortRef.current?.abort();
    const controller = new AbortController();
    detailAbortRef.current = controller;
    const current = () => !controller.signal.aborted && isCurrent(scopeGeneration);
    setError(null);
    detailTargetRef.current = null;
    if (validateScope && [trace.systemKey, trace.sourceSystemKey, trace.sessionSystemKey]
      .some((key) => key && !expectedSystems.includes(key))) {
      clearSelectedTrace();
      setDetailLoading(false);
      setError('链路不存在或无权访问');
      return;
    }
    detailTargetRef.current = trace;
    // Start loading the component and the authorized detail in parallel.
    // Keep the current drawer mounted until its replacement passes validation.
    setDrawerRequested(true);
    setDetailLoading(!refreshing);

    const requestSystemKey = systemKey || trace.sourceSystemKey || undefined;
    try {
      // 仅用户打开选定 Trace 的详情时请求过程子对象；列表/会话预取保持 false。
      const staged = !refreshing && returnContextRef.current?.sessionId
        ? takeTrace(traceKey(scopeGeneration, systemKey || trace.sourceSystemKey, trace.traceId, returnContextRef.current.sessionId))
        : null;
      const detail = staged || await fetchTraceDetail(trace.traceId, {
        signal: controller.signal, includeProcess: true, systemKey: systemKey || trace.sourceSystemKey || undefined,
      });
      if (!current()) return;
      if (!isAuthorizedDetail(detail, trace, expectedSystems, validateScope)) throw new Error('链路不存在或无权访问');
      const opened = { trace: detail, target: trace, generation: scopeGeneration, systemKey: requestSystemKey };
      detailSnapshotRef.current = opened;
      setDetailSnapshot(opened);
      setDrawerRequested(true);
    } catch (err) {
      if (!current()) return;
      clearSelectedTrace();
      setError(err?.response?.status === 404 ? '链路不存在或无权访问' : err.message || '链路详情加载失败');
    } finally {
      if (current()) setDetailLoading(false);
    }
  }, [ready, systemKey, validateScope, expectedSystems, scopeGeneration, isCurrent, clearSelectedTrace]);

  const graphExportAccess = useMemo(() => {
    if (!selectedTrace) return null;
    const current = () => detailSnapshotRef.current === detailSnapshot && isCurrent(detailSnapshot.generation);
    const deny = () => {
      detailAbortRef.current?.abort();
      detailTargetRef.current = null;
      clearSelectedTrace();
      setDetailLoading(false);
      setError('链路不存在或无权访问');
    };
    return {
      isCurrent: current,
      async revalidate(signal) {
        if (signal.aborted || !current()) return false;
        const { target, systemKey: openedSystemKey } = detailSnapshot;
        try {
          const fresh = await fetchTraceDetail(target.traceId, { signal, systemKey: openedSystemKey });
          if (signal.aborted || !current()) return false;
          const freshSystems = detailSystems(fresh);
          if (isAuthorizedDetail(fresh, target, expectedSystems, validateScope)
            && detailSystems(detailSnapshot.trace).every((key) => freshSystems.includes(key))) return true;
          deny();
        } catch (err) {
          if (!signal.aborted && current() && [401, 403, 404].includes(err?.response?.status)) deny();
        }
        return false;
      },
    };
  }, [selectedTrace, detailSnapshot, isCurrent, expectedSystems, validateScope, clearSelectedTrace]);

  useEffect(() => {
    if (!ready) return undefined;

    const restoreTrace = () => {
      const match = window.location.hash.match(/^#trace=([^&]+)/);
      if (!match) return;
      const params = new URLSearchParams(window.location.search);
      const sourceSystemKey = params.get('systemKey');
      const returnContext = readSessionReturnContext(params);
      const sessionSystemKey = sessionSourceSystem(returnContext);
      let traceId;
      try {
        traceId = decodeURIComponent(match[1]);
      } catch {
        detailAbortRef.current?.abort();
        detailTargetRef.current = null;
        clearSelectedTrace();
        setDetailLoading(false);
        setError('链路深链编码无效');
        return;
      }

      // The drawer restores span/view history within its own Trace.
      returnContextRef.current = returnContext;
      const current = detailTargetRef.current;
      if (current?.traceId === traceId && (current.sourceSystemKey ?? null) === sourceSystemKey
        && (current.sessionSystemKey ?? null) === sessionSystemKey) return;
      handleViewDetail({ traceId, sourceSystemKey, sessionSystemKey });
    };

    window.addEventListener('hashchange', restoreTrace);
    window.addEventListener('popstate', restoreTrace);
    return () => {
      window.removeEventListener('hashchange', restoreTrace);
      window.removeEventListener('popstate', restoreTrace);
    };
  }, [ready, handleViewDetail, clearSelectedTrace]);

  useGlobalRefresh(() => Promise.all([
    handleSearch(page),
    detailTargetRef.current ? handleViewDetail(detailTargetRef.current, true) : null,
  ]));

  const clearTraceUrl = useCallback((clearTraceQuery = false) => {
    if (typeof window === 'undefined') return;
    const url = new URL(window.location.href);
    if (clearTraceQuery || url.hash.startsWith('#trace=')) url.searchParams.delete('systemKey');
    url.hash = '';
    if (clearTraceQuery) {
      url.searchParams.delete('traceId');
      url.searchParams.delete('returnTo');
      url.searchParams.delete('returnSessionId');
      url.searchParams.delete('returnSystemKey');
      url.searchParams.delete('returnProducer');
      url.searchParams.delete('returnCallType');
      url.searchParams.delete('returnCallPage');
      url.searchParams.delete('returnLang');
    }
    window.history.replaceState(window.history.state, '', `${url.pathname}${url.search}`);
  }, []);

  const handleCloseModal = useCallback(() => {
    detailAbortRef.current?.abort();
    detailTargetRef.current = null;
    clearSelectedTrace();
    const opener = detailOpenerRef.current;
    setTimeout(() => {
      if (!modalVisibleRef.current && opener?.isConnected) opener.focus();
    }, 0);

    const returnContext = returnContextRef.current;
    returnContextRef.current = null;
    if (returnContext?.sessionId) {
      // T5-D（§N.7.1）：回跳会话详情保全三元组身份，无身份保持旧 URL 形态
      const restoreParams = [`restoreSessionId=${encodeURIComponent(returnContext.sessionId)}`];
      if (returnContext.systemKey && returnContext.producer) {
        restoreParams.push(`systemKey=${encodeURIComponent(returnContext.systemKey)}`);
        restoreParams.push(`producer=${encodeURIComponent(returnContext.producer)}`);
      }
      sw(`/session?${restoreParams.join('&')}`, { replace: true });
      return;
    }

    const externalReturnPath = readExternalReturnPath(new URLSearchParams(window.location.search));
    if (externalReturnPath) {
      sw(externalReturnPath, { replace: true, state: { restoreExternalTraceScroll: true } });
      return;
    }

    const clearTraceQuery = transientTraceRef.current;
    transientTraceRef.current = false;
    clearTraceUrl(clearTraceQuery);
    if (clearTraceQuery) {
      // 深链带来的 traceId 只用于打开这一轮详情，关闭后恢复普通列表。
      setFilters((f) => ({ ...f, traceId: '' }));
      handleSearch(0, '');
    }
  }, [clearTraceUrl, handleSearch, clearSelectedTrace]);

  const navIdx = traces.findIndex((row) => row && row.traceId === selectedTrace?.traceId);
  const navCanPrev = navIdx > 0 || (navIdx === 0 && page > 0);
  const navCanNext = (navIdx >= 0 && navIdx < traces.length - 1)
    || (navIdx === traces.length - 1 && (page + 1) * pageSize < totalElements);

  const handleNavigateAdjacent = useCallback(async (dir) => {
    const currentId = selectedTrace?.traceId;
    const origin = detailTargetRef.current;
    const stillOpen = () => modalVisibleRef.current && detailTargetRef.current === origin && isCurrent(scopeGeneration);
    const idx = traces.findIndex((row) => row && row.traceId === currentId);
    if (dir === 'prev') {
      if (idx > 0) {
        handleViewDetail(traces[idx - 1]);
        return;
      }
      if (idx !== 0 || page <= 0) return;
      const data = await handleSearch(page - 1);
      const content = Array.isArray(data) ? data : (data?.content || []);
      if (stillOpen() && content.length) handleViewDetail(content[content.length - 1]);
      return;
    }
    if (idx >= 0 && idx < traces.length - 1) {
      handleViewDetail(traces[idx + 1]);
      return;
    }
    if (idx !== traces.length - 1 || (page + 1) * pageSize >= totalElements) return;
    const data = await handleSearch(page + 1);
    const content = Array.isArray(data) ? data : (data?.content || []);
    if (stillOpen() && content.length) handleViewDetail(content[0]);
  }, [selectedTrace, traces, page, pageSize, totalElements, handleViewDetail, handleSearch, scopeGeneration, isCurrent]);

  // 接通「会话回放 → 链路详情」入口（nav.openTraceDetail 广播 trace:open，
  // 此前无监听者属既有断链；抽屉挂载于本页，事件到达时直接打开详情）
  useEffect(() => {
    const off = on('trace:open', ({ detail }) => {
      if (detail && detail.traceId) {
        const returnContext = detail.returnContext?.returnTo === 'session' ? detail.returnContext : null;
        returnContextRef.current = returnContext;
        handleViewDetail({
          traceId: detail.traceId,
          sourceSystemKey: detail.returnContext?.sourceSystemKey,
          sessionSystemKey: sessionSourceSystem(returnContext),
        });
      }
    });
    return off;
  }, [handleViewDetail]);

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 20 }}>
      {error && (
        <div style={{
          padding: 10,
          background: '#fff2f0',
          border: '1px solid #ffccc7',
          borderRadius: 6,
          color: '#ff4d4f',
          fontSize: 12,
        }}>
          {ready && error !== '链路不存在或无权访问' && phrase('⚠ 后端数据加载失败，请检查后端服务 — ')}{phrase(error)}
        </div>
      )}

      {/* 筛选栏（0910：压缩宽度让「查询」与筛选项保持同行，窄窗口 flexWrap 自然回退） */}
      <div style={{ display: 'flex', alignItems: 'center', gap: 8, flexWrap: 'nowrap', overflowX: 'auto' }}>
        <input
          placeholder="user.id"
          value={filters.userId}
          onChange={(e) => setFilters(prev => ({ ...prev, userId: e.target.value }))}
          style={inputStyle}
          onFocus={focusStyle}
          onBlur={blurStyle}
        />
        <input
          placeholder="session.id"
          value={filters.sessionId}
          onChange={(e) => setFilters(prev => ({ ...prev, sessionId: e.target.value }))}
          style={inputStyle}
          onFocus={focusStyle}
          onBlur={blurStyle}
        />
        <input
          placeholder="trace.id"
          value={filters.traceId}
          onChange={(e) => setFilters(prev => ({ ...prev, traceId: e.target.value.trim() }))}
          style={{ ...inputStyle, width: 190, fontFamily: 'ui-monospace, SFMono-Regular, Menlo, monospace' }}
          onFocus={focusStyle}
          onBlur={blurStyle}
        />
        <select
          value={filters.intent}
          onChange={(e) => setFilters(prev => ({ ...prev, intent: e.target.value }))}
          style={{ ...selectStyle, maxWidth: 130, flex: 'none' }}
        >
          <option value="">{phrase('全部意图')}</option>
          <option value="TRANSFER">TRANSFER</option>
          <option value="BILL_QUERY">BILL_QUERY</option>
          <option value="WEALTH">WEALTH</option>
          <option value="ORCHESTRATION">ORCHESTRATION</option>
          <option value="CHAT">CHAT</option>
        </select>
        <select
          aria-label={phrase('全部智能体')}
          value={filters.agent}
          onChange={(e) => setFilters(prev => ({ ...prev, agent: e.target.value }))}
          style={{ ...selectStyle, maxWidth: 140, flex: 'none' }}
        >
          <option value="">{phrase('全部智能体')}</option>
          {EXECUTING_AGENT_OPTIONS.map((agent) => (
            <option key={agent} value={agent}>{agent}</option>
          ))}
        </select>
        <label style={{ display: 'inline-flex', alignItems: 'center', gap: 6 }}>
          <span style={{ fontSize: 12, color: 'rgba(0,0,0,.65)', whiteSpace: 'nowrap' }}>
            {phrase('时间范围')}
          </span>
          <select
            aria-label={phrase('时间范围')}
            data-testid="trace-time-range"
            value={filters.timeRange}
            onChange={(e) => setFilters(prev => ({ ...prev, timeRange: e.target.value }))}
            style={{ ...selectStyle, width: 108, flex: 'none' }}
          >
            {LIST_TIME_RANGE_OPTIONS.map((opt) => (
              <option key={opt.value || 'all'} value={opt.value}>
                {phrase(opt.label)}
              </option>
            ))}
          </select>
        </label>
        <button type="button" onClick={() => handleSearch(0)} style={btnStyle}>{phrase('查询')}</button>
      </div>

      {/* Trace 列表 */}
      <div style={{
        background: '#fff',
        borderRadius: 8,
        boxShadow: '0 1px 2px rgba(0,0,0,.03)',
        overflow: 'hidden',
      }}>
        <div style={{
          padding: '14px 20px',
          borderBottom: '1px solid #f0f0f0',
          fontSize: 13,
          fontWeight: 600,
          display: 'flex',
          alignItems: 'center',
          justifyContent: 'space-between',
        }}>
          <span>{phrase('Trace 列表')}</span>
          <span style={{ fontSize: 11, color: 'rgba(0,0,0,.45)', fontWeight: 400 }}>
            {phrase('{0} 条', [traces.length])}
          </span>
        </div>
        <TraceTable
          traces={traces}
          onViewDetail={handleViewDetail}
          loading={loading}
        />
        {totalElements > pageSize && (
          <div style={{
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'flex-end',
            gap: 12,
            padding: '12px 20px',
            borderTop: '1px solid #f0f0f0',
            fontSize: 13,
          }}>
            <span style={{ color: 'rgba(0,0,0,.45)' }}>
              {page * pageSize + 1}-{Math.min((page + 1) * pageSize, totalElements)} / {totalElements}
            </span>
            <button
              onClick={() => handleSearch(page - 1)}
              disabled={page === 0}
              style={page === 0 ? paginationBtnDisabled : paginationBtn}
            >
              {phrase('上一页')}
            </button>
            <span style={{ fontWeight: 500 }}>
              {page + 1} / {Math.ceil(totalElements / pageSize) || 1}
            </span>
            <button
              onClick={() => handleSearch(page + 1)}
              disabled={(page + 1) * pageSize >= totalElements}
              style={(page + 1) * pageSize >= totalElements ? paginationBtnDisabled : paginationBtn}
            >
              {phrase('下一页')}
            </button>
          </div>
        )}
      </div>

      {/* Trace 详情 TVD 抽屉（v2.0） */}
      <TraceTransition active={detailLoading && !modalVisible} />
      {drawerRequested && <TraceDrawerLoadBoundary visible={modalVisible} onClose={handleCloseModal}>
      <Suspense fallback={null}><TraceDetailDrawer
        trace={selectedTrace}
        traces={traces}
        visible={modalVisible}
        graphExportAccess={graphExportAccess}
        onClose={handleCloseModal}
        onNavigate={handleViewDetail}
        navigating={detailLoading}
        navCanPrev={!detailLoading && navCanPrev}
        navCanNext={!detailLoading && navCanNext}
        onNavigateAdjacent={handleNavigateAdjacent}
      /></Suspense></TraceDrawerLoadBoundary>}
    </div>
  );
}

const inputStyle = {
  padding: '6px 12px',
  border: '1px solid #d9d9d9',
  borderRadius: 6,
  fontSize: 13,
  width: 118,
  outline: 'none',
  boxSizing: 'border-box',
  flex: 'none',
};

const selectStyle = {
  padding: '6px 24px 6px 12px',
  border: '1px solid #d9d9d9',
  borderRadius: 6,
  fontSize: 13,
  background: '#fff',
  cursor: 'pointer',
  outline: 'none',
  boxSizing: 'border-box',
};

const btnStyle = {
  padding: '6px 16px',
  background: '#1677ff',
  color: '#fff',
  border: 'none',
  borderRadius: 6,
  fontSize: 13,
  cursor: 'pointer',
};

const paginationBtn = {
  padding: '4px 12px',
  border: '1px solid #d9d9d9',
  borderRadius: 6,
  background: '#fff',
  color: 'rgba(0,0,0,.65)',
  fontSize: 13,
  cursor: 'pointer',
};

const paginationBtnDisabled = {
  padding: '4px 12px',
  border: '1px solid #d9d9d9',
  borderRadius: 6,
  background: '#f5f5f5',
  color: 'rgba(0,0,0,.25)',
  fontSize: 13,
  cursor: 'not-allowed',
};

function focusStyle(e) { e.target.style.borderColor = '#1677ff'; e.target.style.boxShadow = '0 0 0 2px rgba(22,119,255,.1)'; }
function blurStyle(e) { e.target.style.borderColor = '#d9d9d9'; e.target.style.boxShadow = 'none'; }

export default TraceExplorerPage;
