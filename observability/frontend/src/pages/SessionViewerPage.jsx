import { useI18n } from '../i18n/I18nProvider';
import { phrase } from '../i18n/phrases';
import React, { useState, useCallback, useEffect, useRef } from 'react';
import SessionFilter from '../components/SessionFilter';
import SessionTable from '../components/SessionTable';
import SessionDetailModal from '../components/SessionDetailModal';
import TraceTransition, { stageTrace, traceKey } from '../components/trace-detail/TraceTransition';
import { fetchSessions, fetchSessionDetail, fetchTraceDetail } from '../api/client';
import { formatBeijingTime } from '../utils/time';
import { resolveListPage } from '../utils/listQuery';
import { resolveTimeRangeFrom } from '../utils/timeRange';
import useObsDisplayOption from '../hooks/useObsDisplayOption';
import useGlobalRefresh from '../hooks/useGlobalRefresh';
import { isQueryableScope } from '../context/SystemScopeContext';
import { fetchWithScopeValidation, useScopedQuery } from '../hooks/useScopedQuery';
import { normalizeScopeMeta } from '../api/normalizers';
import { openTraceDetail } from '../utils/nav';

function validCalendarDate(value) {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(value)) return false;
  const date = new Date(`${value}T00:00:00Z`);
  return Number.isFinite(date.getTime()) && date.toISOString().startsWith(`${value}T`);
}

function dateSearchParams(fromDate, toDate) {
  if (!validCalendarDate(fromDate) || !validCalendarDate(toDate)) return null;
  // The list and the chosen calendar dates both use Beijing time.
  return {
    from: `${fromDate}T00:00:00+08:00`,
    to: `${toDate}T23:59:59.999999+08:00`,
  };
}

/**
 * 会话回放页 — 筛选栏 + 列表 + 全屏 Modal
 *
 * 筛选：Session ID / User ID / 渠道 / 意图 / 智能体 / 状态
 * 列表：Session ID · User ID · 渠道 · 时间 · 时长 · 轮次 · 意图 · 执行智能体 · Token · 会话状态 · 操作
 * Modal：头部 + 对话轮次 + 会话总结 + 满意度入口
 */
function SessionViewerPage() {
  useI18n();
  const showQueryScope = useObsDisplayOption('showQueryScope');
  // L8 §N.10.1 规则2/3 + 87 P2：按 OBS_SESSION_READ 解析范围，支持 all/single/subset + 跨页校验
  const {
    ready, mode, scopeParams, scopeGeneration, expectedSystems,
    expectedAccessRevision, expectedRollupRevision, selectionInvalidReason,
    validateScope, scope, isCurrent,
  } = useScopedQuery({ permissionCode: 'OBS_SESSION_READ' });
  const [filters, setFilters] = useState({
    sessionId: '',
    userId: '',
    channel: '',
    intent: '',
    agent: '',
    status: '',
    timeRange: '',
    fromDate: '',
    toDate: '',
  });
  const appliedFiltersRef = useRef({});
  const [dateError, setDateError] = useState(null);
  const [sessions, setSessions] = useState([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(null);
  const [detailNotice, setDetailNotice] = useState(null);
  const searchAbortRef = useRef(null);

  // Pagination state
  const [page, setPage] = useState(0);
  const [pageSize] = useState(10);
  const [totalElements, setTotalElements] = useState(0);
  const [appliedSystems, setAppliedSystems] = useState([]);

  // Modal state
  const [modalVisible, setModalVisible] = useState(false);
  const jump = useRef(null);
  const [openingTrace, setOpeningTrace] = useState(false);
  useEffect(() => {
    if (modalVisible) import('../components/trace-detail/TraceDetailDrawer').catch(() => {});
    setOpeningTrace(false);
    return () => jump.current?.abort();
  }, [modalVisible, scopeGeneration]);
  const [selectedSession, setSelectedSession] = useState(null);
  const [detailLoading, setDetailLoading] = useState(false);
  // 裸 ID 多命中 409（§N.7.1）：授权内候选列表，选择后才发精确三元组请求
  const [sessionCandidates, setSessionCandidates] = useState([]);
  const [candidatePageMeta, setCandidatePageMeta] = useState(null);
  const restoreHandledRef = useRef(false);
  const detailAbortRef = useRef(null);

  const handleFilterChange = useCallback((name, value) => {
    setDateError(null);
    setFilters(prev => ({ ...prev, [name]: value }));
  }, []);

  const handleSearch = useCallback(async (pageNum = 0) => {
    const snap = scope.snapshotRef?.current;
    if (!ready || (snap && !isQueryableScope(snap))) return;
    const nextPage = resolveListPage(pageNum);
    searchAbortRef.current?.abort();
    const controller = new AbortController();
    searchAbortRef.current = controller;
    setLoading(true);
    setError(null);
    setAppliedSystems([]);
    try {
      const { timeRange, ...restFilters } = appliedFiltersRef.current;
      const from = resolveTimeRangeFrom(timeRange);
      const result = await fetchWithScopeValidation(() => fetchSessions({
        ...restFilters,
        ...(from ? { from } : {}),
        page: nextPage,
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
      const actualMeta = normalizeScopeMeta(result?.meta ?? result);
      setAppliedSystems(actualMeta.appliedSystems);
      if (data) {
        if (Array.isArray(data)) {
          setSessions(data);
          setTotalElements(data.length);
        } else {
          setSessions(data.content || []);
          setTotalElements(data.totalElements || 0);
        }
      } else {
        setSessions([]);
        setTotalElements(0);
      }
      setPage(nextPage);
    } catch (err) {
      if (controller.signal.aborted || !isCurrent(scopeGeneration) || err?.name === 'AbortError') return;
      setError(err.message);
      setSessions([]);
      setTotalElements(0);
      setAppliedSystems([]);
    } finally {
      if (!controller.signal.aborted && isCurrent(scopeGeneration)) setLoading(false);
    }
  }, [pageSize, ready, scopeParams, scopeGeneration, expectedSystems, expectedAccessRevision, expectedRollupRevision, validateScope, scope.refreshScope, isCurrent]);

  useEffect(() => () => {
    searchAbortRef.current?.abort();
    detailAbortRef.current?.abort();
    loadedGenerationRef.current = null;
    restoreHandledRef.current = false;
  }, [scopeGeneration]);

  // B11：切换范围立即清空旧列表与弹窗状态，防止加载期间旧会话闪回
  useEffect(() => {
    setSessions([]);
    setTotalElements(0);
    setAppliedSystems([]);
    setDetailNotice(null);
    setError(null);
  }, [scopeGeneration]);

  const submitFilters = () => {
    const { timeRange, fromDate, toDate, ...criteria } = filters;
    if (timeRange === 'custom') {
      const bounds = dateSearchParams(fromDate, toDate);
      if (!bounds) return setDateError('请选择有效的起止日期。');
      if (fromDate > toDate) return setDateError('开始日期不得晚于结束日期。');
      appliedFiltersRef.current = { ...criteria, ...bounds };
    } else {
      appliedFiltersRef.current = { ...criteria, timeRange };
    }
    setDateError(null);
    setDetailNotice(null);
    void handleSearch(0);
  };

  // L8：首次挂载与 generation 变化（切系统/切账户/授权变更）时自动加载；
  // 筛选条件变化仍由用户点「查询」触发，避免输入即查询。
  const loadedGenerationRef = useRef(null);
  useEffect(() => {
    if (!ready) {
      setSessions([]);
      setTotalElements(0);
      setModalVisible(false);
      setSelectedSession(null);
      setSessionCandidates([]);
      setCandidatePageMeta(null);
      setError(mode === 'none'
        ? '尚未获系统授权，会话查询已停用。'
        : mode === 'selection-required'
          ? (selectionInvalidReason === 'OPERATION_SCOPE_MISMATCH'
            ? '当前选中的系统包含本页无权访问的范围，请重新选择系统范围。'
            : selectionInvalidReason === 'EMPTY_ROLLUP'
              ? '当前没有计入默认汇总的系统，请显式选择系统范围。'
              : '当前选中的系统已不在授权范围内，请重新选择系统范围。')
          : '系统范围尚未就绪，会话查询暂未开始。');
      return;
    }
    if (loadedGenerationRef.current === scopeGeneration) return;
    loadedGenerationRef.current = scopeGeneration;
    handleSearch();
  }, [ready, mode, selectionInvalidReason, scopeGeneration, handleSearch]);

  useGlobalRefresh(() => handleSearch(page), { enabled: ready });

  const handleViewSession = useCallback(async (session) => {
    if (!ready || !session?.sessionId) return;
    detailAbortRef.current?.abort();
    const controller = new AbortController();
    detailAbortRef.current = controller;
    const current = () => !controller.signal.aborted && isCurrent(scopeGeneration);
    const hasIdentity = Boolean(session.systemKey && session.producer);
    const candidatePage = Number.isInteger(session.candidatePage) ? session.candidatePage : null;
    setError(null);
    setDetailNotice(null);
    if (candidatePage == null) {
      setSessionCandidates([]);
      setCandidatePageMeta(null);
    }
    setModalVisible(false);
    setSelectedSession(null);
    if (Boolean(session.systemKey) !== Boolean(session.producer)) {
      setDetailNotice('会话深链必须提供完整身份（systemKey 与 producer）。');
      return;
    }
    if (validateScope && hasIdentity && !expectedSystems.includes(session.systemKey)) {
      setDetailNotice('会话不存在或无权访问');
      return;
    }
    setDetailLoading(true);
    try {
      const detail = await fetchSessionDetail(
        hasIdentity
          ? { sessionId: session.sessionId, systemKey: session.systemKey, producer: session.producer }
          : session.sessionId,
        {
          signal: controller.signal,
          ...(candidatePage == null ? {} : { page: candidatePage, size: session.candidateSize }),
        },
      );
      if (!current()) return;
      if (!detail || (validateScope && !expectedSystems.includes(detail.systemKey))
        || detail.sessionId !== session.sessionId
        || (hasIdentity && (detail.systemKey !== session.systemKey || detail.producer !== session.producer))) {
        setDetailNotice('会话不存在或无权访问');
        return;
      }
      setSelectedSession(transformSessionDetail(detail));
      setModalVisible(true);
      if (detail.systemKey && detail.producer) {
        const url = new URL(window.location.href);
        url.searchParams.delete('restoreSessionId');
        url.searchParams.set('sessionId', detail.sessionId);
        url.searchParams.set('systemKey', detail.systemKey);
        url.searchParams.set('producer', detail.producer);
        window.history.replaceState(window.history.state, '', `${url.pathname}${url.search}${url.hash}`);
      }
    } catch (err) {
      if (!current()) return;
      // 裸 ID 多命中 409：显示授权内候选（仅 systemKey/producer/sessionId/displayName），
      // 不静默择新；用户选择后才发精确三元组请求。
      const body = err?.response?.data;
      if (body?.code === 'AMBIGUOUS_SESSION_ID' && Array.isArray(body?.data?.candidates)) {
        const candidates = body.data.candidates;
        const reportedTotal = Number(body.data.totalElements);
        const reportedSize = Number(body.data.size);
        const pageOk = candidates.every((c) => c.sessionId === session.sessionId
          && c.systemKey && c.producer && (!validateScope || expectedSystems.includes(c.systemKey)));
        const total = Number.isFinite(reportedTotal) ? reportedTotal : candidates.length;
        if (pageOk && (candidates.length > 0 || total > 1)) {
          setSessionCandidates(candidates);
          setCandidatePageMeta({
            sessionId: session.sessionId,
            page: Number.isFinite(Number(body.data.number)) ? Number(body.data.number) : 0,
            size: Number.isFinite(reportedSize) && reportedSize > 0 ? reportedSize : candidates.length,
            total,
          });
        } else {
          setDetailNotice('会话候选身份与当前系统范围不一致，已停止呈现。');
        }
      } else if (err?.response?.status === 404) {
        setDetailNotice('会话不存在或无权访问');
      } else {
        setError(err.message || '会话详情加载失败');
      }
    } finally {
      if (current()) setDetailLoading(false);
    }
  }, [ready, validateScope, expectedSystems, scopeGeneration, isCurrent]);

  // Trace 详情关闭后通过临时 query 恢复原会话详情；消费后立即清理，避免刷新重复打开。
  // T5-D（§N.7.1）：新 canonical URL（sessionId+systemKey+producer）与旧 restoreSessionId
  // 走同一入口；canonical 保全三元组，旧参数/半身份退化为裸 ID 由后端做授权内解析。
  useEffect(() => {
    if (!ready || restoreHandledRef.current || typeof window === 'undefined') return;
    const params = new URLSearchParams(window.location.search);
    const canonicalSessionId = params.get('sessionId');
    const canonicalSystemKey = params.get('systemKey');
    const canonicalProducer = params.get('producer');
    const restoreSessionId = params.get('restoreSessionId');
    if (!canonicalSessionId && !restoreSessionId) return;

    restoreHandledRef.current = true;
    handleViewSession({
        sessionId: canonicalSessionId || restoreSessionId,
        systemKey: canonicalSystemKey || undefined,
        producer: canonicalProducer || undefined,
      });
  }, [ready, handleViewSession]);

  const handleCloseModal = useCallback(() => {
    detailAbortRef.current?.abort();
    setModalVisible(false);
    setSelectedSession(null);
    setSessionCandidates([]);
    setCandidatePageMeta(null);
    const url = new URL(window.location.href);
    for (const key of ['restoreSessionId', 'sessionId', 'systemKey', 'producer']) url.searchParams.delete(key);
    window.history.replaceState(window.history.state, '', `${url.pathname}${url.search}${url.hash}`);
  }, []);

  const handleTraceClick = useCallback(async (traceId, context = null) => {
    if (traceId) {
      const returnContext = context?.sessionId
        ? {
          returnTo: 'session',
          sessionId: context.sessionId,
          // 身份成对才保全（§N.7.1：半身份不允许，不注入假身份）
          ...(context.systemKey && context.producer
            ? { systemKey: context.systemKey, producer: context.producer }
            : {}),
          ...(context.sourceSystemKey ? { sourceSystemKey: context.sourceSystemKey } : {}),
        }
        : undefined;
      jump.current?.abort();
      const controller = new AbortController();
      jump.current = controller;
      if (!ready || (validateScope && [context?.sourceSystemKey, context?.systemKey]
          .some(k => k && !expectedSystems.includes(k)))) {
        openTraceDetail(traceId, returnContext);
        return;
      }
      const target = systemKey || context?.sourceSystemKey || undefined;
      if (returnContext?.sessionId) {
        setOpeningTrace(true);
        try {
          const detail = await fetchTraceDetail(traceId, { signal: controller.signal, includeProcess: true, systemKey: target });
          if (controller.signal.aborted || !isCurrent(scopeGeneration)) return;
          // The destination performs its normal system and Trace validation before display.
          stageTrace(traceKey(scopeGeneration, target, traceId, returnContext.sessionId), detail);
        } catch (failure) {
          if (controller.signal.aborted || !isCurrent(scopeGeneration)) return;
          setOpeningTrace(false);
          setDetailNotice(failure?.response?.status === 404 ? '链路不存在或无权访问' : '链路详情加载失败');
          return;
        }
        setOpeningTrace(false);
      }
      openTraceDetail(traceId, returnContext);
    }
  }, [ready, validateScope, expectedSystems, systemKey, isCurrent, scopeGeneration]);

  // 满意度提交由详情弹窗直接打后端；这里只是留给外部联动的挂点。
  // 不再往 console 打会话标识 —— sessionId 属于被观测数据，console 会把它们带进浏览器日志。
  const handleSatisfaction = useCallback((rating) => {
    // T04 对接：submitSatisfaction(sessionId, rating)
  }, []);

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
          {phrase('⚠ 后端数据加载失败，请检查后端服务 — ')}{phrase(error)}
        </div>
      )}

      {detailNotice && (
        <div role="status" style={{
          padding: 10,
          background: '#f5f8fc',
          border: '1px solid #d6e2ef',
          borderRadius: 6,
          color: '#284966',
          fontSize: 12,
        }}>
          {phrase(detailNotice)}
        </div>
      )}

      {/* 筛选栏 */}
      <SessionFilter
        filters={filters}
        onChange={handleFilterChange}
        onSearch={submitFilters}
      />
      {dateError && <div role="alert" style={{ color: '#b42318' }}>{phrase(dateError)}</div>}

      {/* 会话列表 */}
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
          <span>{phrase('会话列表')}</span>
          {showQueryScope && appliedSystems.length > 0 && (
            <span data-testid="applied-systems" role="status" style={{ fontSize: 12, color: 'rgba(0,0,0,.65)', maxWidth: '70%', overflowWrap: 'anywhere' }}>
              实际查询范围：{appliedSystems.join('、')}
            </span>
          )}
          <span style={{ fontSize: 11, color: 'rgba(0,0,0,.45)', fontWeight: 400 }}>
            {phrase('{0} 条', [sessions.length])}
          </span>
        </div>
        <SessionTable
          sessions={sessions}
          onViewSession={handleViewSession}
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

      {/* 会话回放 Modal */}
      <TraceTransition active={openingTrace} />
      <SessionDetailModal
        session={selectedSession}
        visible={modalVisible}
        onClose={handleCloseModal}
        onTraceClick={handleTraceClick}
        onSatisfaction={handleSatisfaction}
        satisfactionDisabled={false}
      />

      {/* 裸 ID 多命中候选（§N.7.1）：只显示授权内候选，选择后才发精确三元组请求 */}
      {sessionCandidates.length > 0 && (
        <div
          data-testid="session-candidates"
          role="dialog"
          aria-label="会话消歧"
          style={{
            position: 'fixed',
            top: 0,
            left: 0,
            right: 0,
            bottom: 0,
            background: 'rgba(0,0,0,.45)',
            zIndex: 1100,
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'center',
          }}
        >
          <div
            style={{
              background: '#fff',
              borderRadius: 8,
              width: '90%',
              maxWidth: 520,
              maxHeight: '70vh',
              overflowY: 'auto',
              padding: '20px 24px',
              boxShadow: '0 6px 16px rgba(0,0,0,.08), 0 3px 6px rgba(0,0,0,.12)',
            }}
          >
            <div style={{ fontSize: 15, fontWeight: 600, marginBottom: 8 }}>
              该 Session ID 在授权范围内命中多个会话
            </div>
            <div style={{ fontSize: 12, color: 'rgba(0,0,0,.45)', marginBottom: 16 }}>
              请选择要打开的会话；候选仅含授权内系统，不展示未授权数据。
            </div>
            <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
              {sessionCandidates.map((c) => (
                <button
                  key={`${c.systemKey}/${c.producer}`}
                  type="button"
                  onClick={() => handleViewSession(c)}
                  style={{
                    textAlign: 'left',
                    padding: '10px 14px',
                    border: '1px solid #d9d9d9',
                    borderRadius: 6,
                    background: '#fff',
                    cursor: 'pointer',
                    fontSize: 13,
                  }}
                >
                  <div style={{ fontWeight: 600 }}>{c.displayName || c.sessionId}</div>
                  <div style={{ fontSize: 12, color: 'rgba(0,0,0,.45)', marginTop: 2 }}>
                    {c.systemKey} / {c.producer}
                  </div>
                </button>
              ))}
            </div>
            {candidatePageMeta && candidatePageMeta.total > candidatePageMeta.size && (
              <div style={{ display: 'flex', gap: 8, alignItems: 'center', marginTop: 12 }}>
                <button
                  type="button"
                  disabled={candidatePageMeta.page <= 0}
                  onClick={() => handleViewSession({
                    sessionId: candidatePageMeta.sessionId,
                    candidatePage: candidatePageMeta.page - 1,
                    candidateSize: candidatePageMeta.size,
                  })}
                >
                  候选上一页
                </button>
                <span>
                  {candidatePageMeta.page + 1}
                  {' / '}
                  {Math.max(Math.ceil(candidatePageMeta.total / candidatePageMeta.size), 1)}
                </span>
                <button
                  type="button"
                  disabled={(candidatePageMeta.page + 1) * candidatePageMeta.size >= candidatePageMeta.total}
                  onClick={() => handleViewSession({
                    sessionId: candidatePageMeta.sessionId,
                    candidatePage: candidatePageMeta.page + 1,
                    candidateSize: candidatePageMeta.size,
                  })}
                >
                  候选下一页
                </button>
              </div>
            )}
            <button
              type="button"
              onClick={handleCloseModal}
              style={{
                marginTop: 16,
                padding: '6px 16px',
                border: '1px solid #d9d9d9',
                borderRadius: 6,
                background: '#fff',
                cursor: 'pointer',
                fontSize: 13,
              }}
            >
              取消
            </button>
          </div>
        </div>
      )}
    </div>
  );
}

/** 转换后端数据为前端格式 — 只做数据映射，不做假数据填充 */
function transformSessionDetail(data) {
  if (!data) return null;

  // If turns already exist, return as-is
  if (data.turns && data.turns.length > 0) return data;

  // If timeline exists, convert timeline → turns
  if (data.timeline && data.timeline.length > 0) {
    return {
      ...data,
      turns: data.timeline.map((t, i) => ({
        turnIndex: i + 1,
        time: formatBeijingTime(t.timestamp) || '-',
        intent: t.intent || '-',
        agentPath: t.agentPath || '-',
        confidence: t.confidence || '-',
        duration: t.duration ? `${t.duration}ms` : '-',
        status: t.status || null,
        userMessage: t.query || '',
        aiMessage: t.answer || '',
        tokens: t.tokens == null ? null : t.tokens,
        model: t.model || '-',
        params: t.params || null,
        traceId: t.traceId || null,
      })),
      durationText: data.durationText || formatDuration(data.duration),
      timeRange: data.timeRange || '-',
      domainSwitches: data.domainSwitches || 0,
      tokens: data.tokens == null ? null : data.tokens,
      summary: {
        intentFlow: data.intentFlow || '-',
        domainSwitches: data.domainSwitches || 0,
        totalDuration: data.durationText || formatDuration(data.duration) || '-',
        totalTokens: data.tokens == null ? null : data.tokens,
      },
    };
  }

  // No turns and no timeline — keep turns empty, let Modal show empty state
  return {
    ...data,
    turns: [],
    durationText: data.durationText || formatDuration(data.duration) || '-',
    timeRange: data.timeRange || '-',
    domainSwitches: data.domainSwitches || 0,
    tokens: data.tokens == null ? null : data.tokens,
    summary: {
      intentFlow: data.intentFlow || '-',
      domainSwitches: data.domainSwitches || 0,
      totalDuration: data.durationText || formatDuration(data.duration) || '-',
      totalTokens: data.tokens == null ? null : data.tokens,
    },
  };
}

function formatDuration(ms) {
  if (!ms) return '-';
  if (ms < 1000) return `${ms}ms`;
  const s = Math.floor(ms / 1000);
  if (s < 60) return `${s}s`;
  const m = Math.floor(s / 60);
  const rs = s % 60;
  return `${m}m ${rs}s`;
}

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

export default SessionViewerPage;
