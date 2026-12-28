import React, { useState, useCallback, useEffect, useRef } from 'react';
import { useLocation, useNavigate } from 'react-router-dom';
import { fetchLogs } from '../api/client';
import { formatBeijingTime } from '../utils/time';
import { maskSensitiveText } from '../utils/observabilityView';
import useGlobalRefresh from '../hooks/useGlobalRefresh';
import { fetchWithScopeValidation, useScopedQuery } from '../hooks/useScopedQuery';
import { normalizeScopeMeta } from '../api/normalizers';
import { buildTvdHash } from '../components/trace-detail/tvdModel';
import { useI18n } from '../i18n/I18nProvider';
import { phrase } from '../i18n/phrases';

/**
 * 日志查询页 — 表格 + 级别筛选 + 全文搜索 + TraceID/UserID/SessionID/TurnID 输入
 *
 * 日志条目格式：
 * [LEVEL]  时间戳  [模块] 消息  trace跳转链接
 *
 * 级别配色：INFO(蓝badge) / WARN(黄badge) / ERROR(红badge)
 */
const LEVEL_CONFIG = {
  INFO: { color: '#1677ff', bg: '#e6f4ff', border: '#91caff' },
  WARN: { color: '#faad14', bg: '#fffbe6', border: '#ffe58f' },
  ERROR: { color: '#ff4d4f', bg: '#fff2f0', border: '#ffccc7' },
  DEBUG: { color: '#8c8c8c', bg: '#f5f5f5', border: '#d9d9d9' },
};
const PAGE_SIZE = 50;

function readLogSearchParams(search) {
  const params = new URLSearchParams(search || '');
  return {
    level: params.get('level') || '',
    searchQ: params.get('q') || '',
    searchTraceId: params.get('traceId') || '',
    searchUserId: params.get('userId') || '',
    searchSessionId: params.get('sessionId') || '',
    searchTurnId: params.get('turnId') || '',
    page: 0,
  };
}

function LogViewerPage() {
  useI18n();
  const navigate = useNavigate();
  const location = useLocation();
  const initialQuery = readLogSearchParams(location.search);
  // L8 §N.10.1 规则2/3 + 87 P2：按 OBS_LOG_READ 解析范围，支持 all/single/subset + 跨页校验（B16）
  const {
    ready, mode, scopeParams, scopeGeneration, expectedSystems,
    expectedAccessRevision, expectedRollupRevision, selectionInvalidReason,
    validateScope, scope, isCurrent,
  } = useScopedQuery({ permissionCode: 'OBS_LOG_READ' });
  const [logResult, setLogResult] = useState(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(null);
  const logAbortRef = useRef(null);

  // 筛选
  const [searchQ, setSearchQ] = useState(initialQuery.searchQ);
  const [searchTraceId, setSearchTraceId] = useState(initialQuery.searchTraceId);
  const [searchUserId, setSearchUserId] = useState(initialQuery.searchUserId);
  const [searchSessionId, setSearchSessionId] = useState(initialQuery.searchSessionId);
  const [searchTurnId, setSearchTurnId] = useState(initialQuery.searchTurnId);

  // 刷新、分页和切换系统都沿用已提交的筛选条件。
  const [query, setQuery] = useState(initialQuery);
  const queryRef = useRef(initialQuery);
  const { level, page } = query;
  const visibleResult = ready && logResult?.generation === scopeGeneration && logResult?.query === query
    ? logResult : null;
  const logs = visibleResult?.logs ?? [];
  const totalElements = visibleResult?.totalElements ?? 0;

  const scopeRef = useRef(null);
  scopeRef.current = {
    ready,
    mode,
    scopeParams,
    scopeGeneration,
    expectedSystems,
    expectedAccessRevision,
    expectedRollupRevision,
    selectionInvalidReason,
    validateScope,
    refreshScope: scope.refreshScope,
    isCurrent,
  };

  // B11：切换范围立即清空旧日志与错误
  useEffect(() => {
    setLogResult(null);
    setError(null);
  }, [scopeGeneration]);

  const loadLogs = useCallback(async (overrideParams) => {
    const requestedQuery = overrideParams ? { ...queryRef.current, ...overrideParams } : queryRef.current;
    queryRef.current = requestedQuery;
    setQuery(requestedQuery);
    const sc = scopeRef.current;
    // L8 §N.10.1 规则1/4 + B03/B16：范围未就绪/零授权/跨页不匹配时停业务查询并给受控提示
    if (!sc.ready) {
      logAbortRef.current?.abort();
      setError(sc.mode === 'none'
        ? '尚未获系统授权，日志查询已停用。'
        : sc.mode === 'selection-required'
          ? (sc.selectionInvalidReason === 'OPERATION_SCOPE_MISMATCH'
            ? '当前选中的系统包含本页无权访问的范围，请重新选择系统范围。'
            : sc.selectionInvalidReason === 'EMPTY_ROLLUP'
              ? '当前没有计入默认汇总的系统，请显式选择系统范围。'
              : '当前选中的系统已不在授权范围内，请重新选择系统范围。')
          : '系统范围尚未就绪，日志查询暂未开始。');
      setLogResult(null);
      setLoading(false);
      return;
    }
    logAbortRef.current?.abort();
    const controller = new AbortController();
    logAbortRef.current = controller;
    setLoading(true);
    setError(null);
    try {
      const scopedResult = await fetchWithScopeValidation(() => fetchLogs({
        level: requestedQuery.level || undefined,
        q: requestedQuery.searchQ || undefined,
        traceId: requestedQuery.searchTraceId || undefined,
        userId: requestedQuery.searchUserId || undefined,
        sessionId: requestedQuery.searchSessionId || undefined,
        turnId: requestedQuery.searchTurnId || undefined,
        page: requestedQuery.page,
        size: PAGE_SIZE,
        ...sc.scopeParams,
        signal: controller.signal,
        includeMeta: sc.validateScope,
      }), {
        expectedSystems: sc.expectedSystems,
        expectedAccessRevision: sc.expectedAccessRevision,
        expectedRollupRevision: sc.expectedRollupRevision,
        validate: sc.validateScope,
        refreshScope: sc.refreshScope,
        metaOf: (value) => value?.meta ?? normalizeScopeMeta(value),
        isCurrent: () => !controller.signal.aborted && sc.isCurrent(sc.scopeGeneration),
      });
      const result = scopedResult?.data ?? scopedResult;
      if (controller.signal.aborted || !sc.isCurrent(sc.scopeGeneration)) return;
      setLogResult(result ? {
        generation: sc.scopeGeneration,
        query: requestedQuery,
        logs: result.content || [],
        totalElements: result.totalElements || 0,
      } : null);
    } catch (err) {
      if (controller.signal.aborted || !sc.isCurrent(sc.scopeGeneration) || err?.name === 'AbortError') return;
      setError(err.message);
      setLogResult(null);
    } finally {
      if (!controller.signal.aborted && sc.isCurrent(sc.scopeGeneration)) setLoading(false);
    }
  }, []); // 空依赖，通过 ref 绕过 stale closure

  // L8：首次挂载与 generation 变化（切系统/切账户/授权变更）时自动加载；
  // 筛选变化仍由用户点「查询」触发。
  const loadedGenerationRef = useRef(null);
  useEffect(() => {
    if (!ready) { loadLogs(); return; }
    if (loadedGenerationRef.current === scopeGeneration) return;
    loadedGenerationRef.current = scopeGeneration;
    loadLogs({ page: 0 });
  }, [ready, scopeGeneration, loadLogs]);

  const lastSearchRef = useRef(location.search);
  useEffect(() => {
    if (lastSearchRef.current === location.search) return;
    lastSearchRef.current = location.search;
    const next = readLogSearchParams(location.search);
    setSearchQ(next.searchQ);
    setSearchTraceId(next.searchTraceId);
    setSearchUserId(next.searchUserId);
    setSearchSessionId(next.searchSessionId);
    setSearchTurnId(next.searchTurnId);
    if (ready) loadLogs(next);
    else {
      queryRef.current = next;
      setQuery(next);
    }
  }, [location.search, ready, loadLogs]);

  useEffect(() => () => {
    logAbortRef.current?.abort();
    loadedGenerationRef.current = null;
  }, [scopeGeneration]);

  useGlobalRefresh(loadLogs);

  const isLoading = loading || (ready && loadedGenerationRef.current !== scopeGeneration);

  const handleTraceClick = (log) => {
    if (log.traceId && log.systemKey) {
      // 必须走 SPA 路由：window.location.href 是绝对路径，在 /obs/ 前缀部署下
      // 会把 /obs 吃掉并整页跳转，直接被 nginx 兜底到手机银行站点（0915 同类问题）。
      const query = new URLSearchParams(log.spanId
        ? { systemKey: log.systemKey }
        : { traceId: log.traceId, systemKey: log.systemKey });
      const hash = log.spanId ? buildTvdHash(log.traceId, 'wf', log.spanId) : '';
      navigate(`/trace?${query}${hash}`);
    }
  };

  const handleSearch = () => {
    loadLogs({ searchQ, searchTraceId, searchUserId, searchSessionId, searchTurnId, page: 0 });
  };

  const handleLevelChange = (lvl) => {
    loadLogs({ level: lvl, page: 0 });
  };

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
          ⚠ {phrase('后端数据加载失败，请稍后重试 — ')}{phrase(error)}
        </div>
      )}

      {/* 筛选栏 */}
      <div style={{
        display: 'flex',
        alignItems: 'center',
        gap: 10,
        flexWrap: 'wrap',
      }}>
        {/* 级别筛选 pills */}
        <span style={{ fontSize: 11, color: 'rgba(0,0,0,.65)', fontWeight: 600 }}>{phrase('级别:')}</span>
        {['', 'INFO', 'WARN', 'ERROR'].map((lvl) => (
          <div
            key={lvl || 'ALL'}
            onClick={() => handleLevelChange(lvl)}
            style={{
              padding: '4px 10px',
              borderRadius: 16,
              fontSize: 11,
              fontWeight: 500,
              cursor: 'pointer',
              background: level === lvl ? '#e6f4ff' : '#f5f5f5',
              color: level === lvl ? '#1677ff' : 'rgba(0,0,0,.65)',
              border: `1px solid ${level === lvl ? '#91caff' : '#d9d9d9'}`,
              transition: 'all 180ms',
            }}
          >
            {lvl || phrase('全部')}
          </div>
        ))}

        <span style={{ width: 1, height: 20, background: '#d9d9d9', margin: '0 4px' }} />

        {/* 输入框 */}
        <input
          placeholder="user.id"
          value={searchUserId}
          onChange={(e) => setSearchUserId(e.target.value)}
          style={inputStyle}
          onFocus={focusStyle}
          onBlur={blurStyle}
        />
        <input
          placeholder="session.id"
          value={searchSessionId}
          onChange={(e) => setSearchSessionId(e.target.value)}
          style={inputStyle}
          onFocus={focusStyle}
          onBlur={blurStyle}
        />
        <input
          placeholder="turn.id"
          value={searchTurnId}
          onChange={(e) => setSearchTurnId(e.target.value)}
          style={inputStyle}
          onFocus={focusStyle}
          onBlur={blurStyle}
        />
        <input
          placeholder="trace.id"
          value={searchTraceId}
          onChange={(e) => setSearchTraceId(e.target.value)}
          style={{
            ...inputStyle,
            fontFamily: '"JetBrains Mono", "SF Mono", Consolas, monospace',
            fontSize: 12,
          }}
          onFocus={focusStyle}
          onBlur={blurStyle}
        />
        <input
          placeholder={phrase('全文搜索')}
          value={searchQ}
          onChange={(e) => setSearchQ(e.target.value)}
          style={{ ...inputStyle, width: 200 }}
          onFocus={focusStyle}
          onBlur={blurStyle}
        />
        <button onClick={handleSearch} style={btnStyle}>{phrase('查询')}</button>

        {(visibleResult || !isLoading) && (
          <span style={{ marginLeft: 'auto', fontSize: 12, color: 'rgba(0,0,0,.45)' }}>
            {phrase('共 ')}{totalElements}{phrase(' 条')}
          </span>
        )}
      </div>

      <div style={{ fontSize: 11, color: '#595959', background: '#f6f8fa', border: '1px solid #e5e7eb', borderRadius: 6, padding: '8px 10px' }}>
        {phrase('展示层会对手机号、卡号、证件号、邮箱和密钥做二次脱敏；原始留底仅允许通过受审计的授权流程访问。')}
      </div>

      {!isLoading && logs.length > 0 && (
        <div style={{ fontSize: 12, color: '#595959' }}>
          {phrase('当前列表未提供来源事件序号，无法逐条核验源事件。')}
        </div>
      )}

      {/* 日志列表 */}
      <div style={{
        background: '#fff',
        borderRadius: 8,
        boxShadow: '0 1px 2px rgba(0,0,0,.03)',
        overflow: 'hidden',
      }}>
        {isLoading && (
          <div style={{ padding: 24, textAlign: 'center', color: 'rgba(0,0,0,.45)' }}>
            {phrase('加载中...')}
          </div>
        )}
        {!isLoading && logs.length === 0 && (
          <div style={{ padding: 24, textAlign: 'center', color: 'rgba(0,0,0,.45)' }}>
            {phrase('暂无日志数据')}
          </div>
        )}
        {!isLoading && logs.map((log, idx) => {
          const lvlConfig = LEVEL_CONFIG[log.level] || LEVEL_CONFIG.INFO;
          return (
            <div
              key={log.id || idx}
              style={{
                padding: '8px 12px',
                borderBottom: '1px solid #f0f0f0',
                fontFamily: '"JetBrains Mono", "SF Mono", Consolas, monospace',
                fontSize: 12,
                lineHeight: 1.6,
                display: 'flex',
                gap: 12,
                alignItems: 'flex-start',
                flexWrap: 'wrap',
              }}
              onMouseEnter={(e) => { e.currentTarget.style.background = '#fafafa'; }}
              onMouseLeave={(e) => { e.currentTarget.style.background = 'transparent'; }}
            >
              {/* 级别 Badge */}
              <span
                style={{
                  width: 44,
                  flexShrink: 0,
                  fontWeight: 600,
                  display: 'inline-block',
                  textAlign: 'center',
                  padding: '1px 0',
                  borderRadius: 3,
                  fontSize: 11,
                  background: lvlConfig.bg,
                  color: lvlConfig.color,
                  border: `1px solid ${lvlConfig.border}`,
                }}
              >
                {log.level || 'INFO'}
              </span>

              {/* 时间戳 */}
              <span style={{ color: 'rgba(0,0,0,.45)', whiteSpace: 'nowrap' }}>
                {formatBeijingTime(log.timestamp) || '-'}
              </span>

              {log.id != null && (
                <span
                  aria-label={`日志记录 ID ${log.id}`}
                  title="日志记录 ID"
                  style={{ color: '#595959', whiteSpace: 'nowrap', fontVariantNumeric: 'tabular-nums' }}
                >
                  #{log.id}
                </span>
              )}

              <span
                aria-label={log.systemKey ? `日志所属系统 ${log.systemKey}` : '日志所属系统未提供'}
                style={{ color: '#595959', background: '#f5f5f5', padding: '1px 6px', borderRadius: 3 }}
              >
                {log.systemKey || '归属未提供'}
              </span>

              {/* 消息内容 */}
              <span style={{ flex: '1 1 320px', minWidth: 0, wordBreak: 'break-word' }}>
                [{maskSensitiveText(log.module || log.serviceName || '-')}] {maskSensitiveText(log.message || '')}
                {log.responseCodeStatus && log.responseCodeStatus !== 'NOT_PROVIDED' && (
                  <span aria-label={`响应码状态 ${log.responseCodeStatus}`} style={{ marginLeft: 8, color: '#595959' }}>
                    响应码 {maskSensitiveText(log.responseCode ?? '—')} · {log.responseCodeStatus === 'CONFLICT' ? '冲突' : '未知'}
                  </span>
                )}
                {log.traceId && log.systemKey && (
                  <button
                    type="button"
                    aria-label={`查看Trace ${log.traceId}`}
                    onClick={() => handleTraceClick(log)}
                    style={{
                      border: 0, padding: 0, background: 'transparent', font: 'inherit',
                      color: 'rgba(0,0,0,.45)',
                      cursor: 'pointer',
                      marginLeft: 8,
                    }}
                    onMouseEnter={(e) => { e.currentTarget.style.color = '#1677ff'; e.currentTarget.style.textDecoration = 'underline'; }}
                    onMouseLeave={(e) => { e.currentTarget.style.color = 'rgba(0,0,0,.45)'; e.currentTarget.style.textDecoration = 'none'; }}
                  >
                    trace {(log.traceId.length > 8 ? log.traceId.substring(0, 8) + '…' : log.traceId)} ↗
                  </button>
                )}
                {log.sessionId && log.systemKey && log.producer && (
                  <button type="button" aria-label={`查看会话 ${log.sessionId}`}
                    onClick={() => navigate(`/session?${new URLSearchParams({ sessionId: log.sessionId, systemKey: log.systemKey, producer: log.producer })}`)}
                    style={{ border: 0, padding: 0, marginLeft: 8, background: 'transparent', color: '#1677ff', cursor: 'pointer', font: 'inherit' }}>
                    session {log.sessionId} ↗
                  </button>
                )}
                {log.turnId && (
                  <span aria-label={`日志轮次 ${log.turnId}`} style={{ marginLeft: 8, color: '#595959' }}>
                    turn {maskSensitiveText(log.turnId)}
                  </span>
                )}
              </span>
            </div>
          );
        })}
      </div>

      {/* 分页 */}
      {totalElements > PAGE_SIZE && (
        <div style={{ display: 'flex', justifyContent: 'center', gap: 8 }}>
          <button
            onClick={() => loadLogs({ page: page - 1 })}
            disabled={page === 0}
            style={{ ...btnStyle, background: page === 0 ? '#d9d9d9' : '#1677ff' }}
          >
            {phrase('上一页')}
          </button>
          <span style={{ padding: '6px 12px', fontSize: 13, color: 'rgba(0,0,0,.65)' }}>
            {page + 1} / {Math.ceil(totalElements / PAGE_SIZE)}
          </span>
          <button
            onClick={() => loadLogs({ page: page + 1 })}
            disabled={(page + 1) * PAGE_SIZE >= totalElements}
            style={{ ...btnStyle, background: (page + 1) * PAGE_SIZE >= totalElements ? '#d9d9d9' : '#1677ff' }}
          >
            {phrase('下一页')}
          </button>
        </div>
      )}
    </div>
  );
}

const inputStyle = {
  padding: '6px 12px',
  border: '1px solid #d9d9d9',
  borderRadius: 6,
  fontSize: 13,
  width: 160,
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

function focusStyle(e) { e.target.style.borderColor = '#1677ff'; e.target.style.boxShadow = '0 0 0 2px rgba(22,119,255,.1)'; }
function blurStyle(e) { e.target.style.borderColor = '#d9d9d9'; e.target.style.boxShadow = 'none'; }

export default LogViewerPage;
