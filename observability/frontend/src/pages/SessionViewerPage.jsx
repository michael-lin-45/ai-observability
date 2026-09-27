import React, { useState, useCallback, useEffect, useRef } from 'react';
import SessionFilter from '../components/SessionFilter';
import SessionTable from '../components/SessionTable';
import SessionDetailModal from '../components/SessionDetailModal';
import { fetchSessions, fetchSessionDetail } from '../api/client';
import { formatBeijingTime } from '../utils/time';
import { resolveListPage } from '../utils/listQuery';
import useGlobalRefresh from '../hooks/useGlobalRefresh';
import { openTraceDetail } from '../utils/nav';

/**
 * 会话回放页 — 筛选栏 + 列表 + 全屏 Modal
 *
 * 筛选：Session ID / User ID / 渠道 / 意图 / 智能体 / 状态
 * 列表：Session ID · User ID · 渠道 · 时间 · 时长 · 轮次 · 意图 · 执行智能体 · Token · 会话状态 · 操作
 * Modal：头部 + 对话轮次 + 会话总结 + 满意度入口
 */
function SessionViewerPage() {
  const [filters, setFilters] = useState({
    sessionId: '',
    userId: '',
    channel: '',
    intent: '',
    agent: '',
    status: '',
  });
  const [sessions, setSessions] = useState([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(null);

  // Pagination state
  const [page, setPage] = useState(0);
  const [pageSize] = useState(10);
  const [totalElements, setTotalElements] = useState(0);

  // Modal state
  const [modalVisible, setModalVisible] = useState(false);
  const [selectedSession, setSelectedSession] = useState(null);
  const [detailLoading, setDetailLoading] = useState(false);
  const restoreHandledRef = useRef(false);

  const handleFilterChange = useCallback((name, value) => {
    setFilters(prev => ({ ...prev, [name]: value }));
  }, []);

  const handleSearch = useCallback(async (pageNum = 0) => {
    const nextPage = resolveListPage(pageNum);
    setLoading(true);
    setError(null);
    try {
      const data = await fetchSessions({ ...filters, page: nextPage, size: pageSize });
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
      setError(err.message);
      setSessions([]);
      setTotalElements(0);
    } finally {
      setLoading(false);
    }
  }, [filters, pageSize]);

  // Auto-load sessions on mount
  useEffect(() => {
    handleSearch();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  useGlobalRefresh(() => handleSearch(page));

  const handleViewSession = useCallback(async (session) => {
    setModalVisible(true);
    setDetailLoading(true);
    // Immediately transform to avoid crash on missing summary/turns
    setSelectedSession(transformSessionDetail(session));

    try {
      const detail = await fetchSessionDetail(session.sessionId);
      if (detail) {
        setSelectedSession(transformSessionDetail(detail));
      }
    } catch (err) {
      // Keep the row-level transform as fallback; turns may be empty
    } finally {
      setDetailLoading(false);
    }
  }, []);

  // Trace 详情关闭后通过临时 query 恢复原会话详情；消费后立即清理，避免刷新重复打开。
  useEffect(() => {
    if (restoreHandledRef.current || typeof window === 'undefined') return;
    const params = new URLSearchParams(window.location.search);
    const restoreSessionId = params.get('restoreSessionId');
    if (!restoreSessionId) return;

    restoreHandledRef.current = true;
    const url = new URL(window.location.href);
    url.searchParams.delete('restoreSessionId');
    window.history.replaceState(window.history.state, '', `${url.pathname}${url.search}${url.hash}`);
    handleViewSession({ sessionId: restoreSessionId });
  }, [handleViewSession]);

  const handleCloseModal = useCallback(() => {
    setModalVisible(false);
    setSelectedSession(null);
  }, []);

  const handleTraceClick = useCallback((traceId, context = null) => {
    if (traceId) {
      const returnContext = context?.sessionId
        ? { returnTo: 'session', sessionId: context.sessionId }
        : undefined;
      openTraceDetail(traceId, returnContext);
    }
  }, []);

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
          ⚠ 后端数据加载失败，请检查后端服务 — {error}
        </div>
      )}

      {/* 筛选栏 */}
      <SessionFilter
        filters={filters}
        onChange={handleFilterChange}
        onSearch={() => handleSearch(0)}
      />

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
          <span>会话列表</span>
          <span style={{ fontSize: 11, color: 'rgba(0,0,0,.45)', fontWeight: 400 }}>
            {sessions.length} 条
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
              上一页
            </button>
            <span style={{ fontWeight: 500 }}>
              {page + 1} / {Math.ceil(totalElements / pageSize) || 1}
            </span>
            <button
              onClick={() => handleSearch(page + 1)}
              disabled={(page + 1) * pageSize >= totalElements}
              style={(page + 1) * pageSize >= totalElements ? paginationBtnDisabled : paginationBtn}
            >
              下一页
            </button>
          </div>
        )}
      </div>

      {/* 会话回放 Modal */}
      <SessionDetailModal
        session={selectedSession}
        visible={modalVisible}
        onClose={handleCloseModal}
        onTraceClick={handleTraceClick}
        onSatisfaction={handleSatisfaction}
        satisfactionDisabled={false}
      />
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
        tokens: t.tokens || 0,
        model: t.model || '-',
        params: t.params || null,
        traceId: t.traceId || null,
      })),
      durationText: data.durationText || formatDuration(data.duration),
      timeRange: data.timeRange || '-',
      domainSwitches: data.domainSwitches || 0,
      tokens: data.tokens || 0,
      summary: {
        intentFlow: data.intentFlow || '-',
        domainSwitches: data.domainSwitches || 0,
        totalDuration: data.durationText || formatDuration(data.duration) || '-',
        totalTokens: data.tokens || 0,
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
    tokens: data.tokens || 0,
    summary: {
      intentFlow: data.intentFlow || '-',
      domainSwitches: data.domainSwitches || 0,
      totalDuration: data.durationText || formatDuration(data.duration) || '-',
      totalTokens: data.tokens || 0,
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
