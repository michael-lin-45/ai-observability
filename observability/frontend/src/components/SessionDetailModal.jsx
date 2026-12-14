import React, { useState, useEffect, useRef } from 'react';
import ChatBubble from './ChatBubble';
import ExecutionStatusBadge from './ExecutionStatusBadge';
import SessionContextChain from './SessionContextChain';
import SessionBusinessResult from './SessionBusinessResult';
import SessionPresentation from './SessionPresentation';
import EvidenceValue from './EvidenceValue';
import { submitSatisfaction } from '../api/client';
import { maskSensitiveText } from '../utils/observabilityView';
import { useI18n } from '../i18n/I18nProvider';
import { phrase } from '../i18n/phrases';

/**
 * SessionDetailModal — 全屏会话回放 Modal
 *
 * 参照 dashboard-v15 session-modal:
 * - 头部: Session ID + 状态 Badge + 元信息
 * - 对话轮次: Turn Header + 用户消息 + AI 回复 + 元信息
 * - 会话总结: 意图流 + 域切换 + 总耗时 + 总 Token
 * - 底部: 👍/👎 满意度按钮（真正调用 POST /api/v1/ai/satisfaction）
 *
 * Props:
 * - session: 会话详情对象
 * - visible: boolean
 * - onClose: () => void
 * - onTraceClick: (traceId, { sessionId }) => void
 * - onSatisfaction: (rating) => void
 * - satisfactionDisabled: boolean
 */
function SessionDetailModal({
  session,
  visible,
  onClose,
  onTraceClick,
  onSatisfaction,
  satisfactionDisabled = false,
}) {
  useI18n();
  const [submittingRating, setSubmittingRating] = useState(false);
  // OJD-60: a bare session id is not an identity in a multi-system console.
  const [submittedRatings, setSubmittedRatings] = useState({});
  const [ratingError, setRatingError] = useState('');
  const currentRatingKey = session ? JSON.stringify([session.systemKey ?? null, session.producer ?? null, session.sessionId]) : '';
  const submittedRating = submittedRatings[currentRatingKey] || null;
  const feedbackDisabled = satisfactionDisabled || !session?.systemKey || !session?.producer || !session?.sessionId;
  const requestState = useRef({ key: '', generation: 0, pending: false, mounted: true });
  const viewKey = JSON.stringify([currentRatingKey, visible, feedbackDisabled]);
  if (requestState.current.key !== viewKey) {
    requestState.current = { key: viewKey, generation: requestState.current.generation + 1, pending: false, mounted: true };
  }
  useEffect(() => {
    requestState.current.mounted = true;
    return () => { requestState.current.mounted = false; requestState.current.generation += 1; };
  }, []);

  // 会话切换时清掉提交中的中间态
  useEffect(() => {
    setSubmittingRating(false);
    setRatingError('');
  }, [viewKey]);

  // ESC 关闭弹窗（兼容遮罩/✕ 之外的键盘关闭）
  useEffect(() => {
    if (!visible) return;
    const onKey = (e) => { if (e.key === 'Escape') onClose(); };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [visible, onClose]);

  if (!visible || !session) return null;

  const turns = session.turns || [];

  /** 真正调用后端满意度 API */
  const handleSatisfaction = async (rating) => {
    if (feedbackDisabled || submittedRating || requestState.current.pending || !visible) return;

    const generation = requestState.current.generation;
    const isCurrent = () => requestState.current.mounted && requestState.current.generation === generation;
    requestState.current.pending = true;
    setSubmittingRating(true);
    setRatingError('');
    try {
      await submitSatisfaction({
        sessionId: session.sessionId,
        systemKey: session.systemKey,
        producer: session.producer,
        rating: rating === 'like' ? 'satisfied' : 'unsatisfied',
        reason: rating === 'like' ? '用户满意' : '用户不满意',
      });
      if (!isCurrent()) return;
      setSubmittedRatings((prev) => ({ ...prev, [currentRatingKey]: rating }));
      // 同时回调外部 handler
      if (onSatisfaction) onSatisfaction(rating);
    } catch (err) {
      if (isCurrent()) setRatingError('评价提交失败，请确认权限后重试。');
    } finally {
      if (isCurrent()) { requestState.current.pending = false; setSubmittingRating(false); }
    }
  };

  return (
    <div
      role="dialog"
      aria-label={phrase('会话回放')}
      style={{
        position: 'fixed',
        top: 0,
        left: 0,
        right: 0,
        bottom: 0,
        background: 'rgba(0,0,0,.45)',
        zIndex: 1000,
        display: 'flex',
        alignItems: 'center',
        justifyContent: 'center',
      }}
      onClick={(e) => { if (e.target === e.currentTarget) onClose(); }}
    >
      <div
        style={{
          background: '#fff',
          borderRadius: 8,
          width: '90%',
          maxWidth: 960,
          maxHeight: '85vh',
          display: 'flex',
          flexDirection: 'column',
          overflow: 'hidden',
          boxShadow: '0 6px 16px rgba(0,0,0,.08), 0 3px 6px rgba(0,0,0,.12)',
        }}
      >
        {/* Modal 头部 */}
        <div
          style={{
            padding: '16px 24px',
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'space-between',
            borderBottom: '1px solid #f0f0f0',
          }}
        >
          <span style={{ fontSize: 16, fontWeight: 600 }}>💬 {phrase('会话回放')}</span>
          <span
            onClick={onClose}
            style={{
              cursor: 'pointer',
              fontSize: 18,
              color: 'rgba(0,0,0,.65)',
              padding: '4px 8px',
              borderRadius: 4,
            }}
            onMouseEnter={(e) => { e.currentTarget.style.background = '#f5f5f5'; }}
            onMouseLeave={(e) => { e.currentTarget.style.background = 'transparent'; }}
          >
            ✕
          </span>
        </div>

        {/* Modal 主体 */}
        <div style={{ flex: 1, overflowY: 'auto', padding: '20px 24px' }}>
          {/* ── 会话头部 ── */}
          <div
            style={{
              background: '#fff',
              borderRadius: 8,
              boxShadow: '0 1px 2px rgba(0,0,0,.03), 0 1px 6px -1px rgba(0,0,0,.02)',
              padding: '20px 24px',
              marginBottom: 16,
              display: 'flex',
              justifyContent: 'space-between',
              alignItems: 'flex-start',
              flexWrap: 'wrap',
              gap: 16,
            }}
          >
            <div style={{ display: 'flex', flexDirection: 'column', gap: 4 }}>
              {/* Session ID + 状态 */}
              <div style={{ fontSize: 18, fontWeight: 700, display: 'flex', alignItems: 'center', gap: 10 }}>
                <span style={{ fontFamily: '"JetBrains Mono", monospace' }}>
                  {session.sessionId || '-'}
                </span>
                <ExecutionStatusBadge status={session.status} />
              </div>

              {/* 归属（T5-D §N.10.1）：详情头部保全 systemKey/producer，旧行无身份不渲染 */}
              {(session.systemKey || session.producer) ? (
                <span
                  data-testid="session-identity"
                  style={{ display: 'inline-flex', alignItems: 'center', gap: 6, fontSize: 12, marginTop: 4 }}
                >
                  <span
                    style={{
                      fontFamily: '"JetBrains Mono", monospace',
                      padding: '2px 8px',
                      borderRadius: 4,
                      background: '#e6f4ff',
                      color: '#1677ff',
                      border: '1px solid #91caff',
                    }}
                  >
                    系统 {session.systemKey}
                  </span>
                  {session.producer ? (
                    <span
                      style={{
                        padding: '2px 8px',
                        borderRadius: 4,
                        background: '#f6ffed',
                        color: '#389e0d',
                        border: '1px solid #b7eb8f',
                      }}
                    >
                      Producer {session.producer}
                    </span>
                  ) : null}
                </span>
              ) : null}

              {/* 元信息 */}
              <div style={{ display: 'flex', gap: 20, flexWrap: 'wrap', marginTop: 8 }}>
                <MetaItem icon="👤" label={session.userId} />
                <MetaItem icon="📱" label={session.channel} />
                <MetaItem icon="🕐" label={session.timeRange} />
                <MetaItem icon="⏱" label={<EvidenceValue field="session.duration" value={session.totalDurationMs}
                  evidence={session.fieldEvidence?.duration} missingLabel="时长缺数" format={v => session.durationText || `${v}ms`} />} bold />
                <MetaItem icon="🔄" label={phrase('{0} 轮', [turns.length])} />
                {session.domainSwitches > 0 && (
                  <MetaItem icon="🔀" label={phrase('{0}次域切换', [session.domainSwitches])} />
                )}
                <MetaItem icon="🪙" label={<EvidenceValue field="session.tokens" value={session.tokens}
                  evidence={session.fieldEvidence?.tokens} missingLabel={phrase('Token 缺数')}
                  format={v => `${Number(v).toLocaleString()} tokens${session.tokensSource === 'span' ? phrase('（链路合计）') : ''}`} />} />
              </div>
            </div>

            {/* 操作按钮 */}
            <div style={{ display: 'flex', gap: 8 }}>
              {onTraceClick && headerTraceIds(session).map((traceId) => (
                <button
                  key={traceId}
                  onClick={() => onTraceClick(traceId, {
                    sessionId: session.sessionId,
                    systemKey: session.systemKey,
                    producer: session.producer,
                  })}
                  style={{
                    padding: '6px 16px',
                    background: '#1677ff',
                    color: '#fff',
                    border: 'none',
                    borderRadius: 6,
                    fontSize: 13,
                    cursor: 'pointer',
                  }}
                >
                  {phrase('查看链路')} {traceId.slice(0, 8)} →
                </button>
              ))}
            </div>
          </div>

          <SessionContextChain chain={session.contextChain} />
          {/* ── 对话轮次 ── */}
          {turns.map((turn, idx) => {
            return (
              <div
                key={idx}
                style={{
                  background: '#fff',
                  borderRadius: 8,
                  boxShadow: '0 1px 2px rgba(0,0,0,.03)',
                  marginBottom: 16,
                  overflow: 'hidden',
                }}
              >
                {/* Turn Header */}
                <div
                  style={{
                    display: 'flex',
                    alignItems: 'center',
                    justifyContent: 'space-between',
                    padding: '10px 20px',
                    background: '#fafafa',
                    borderBottom: '1px solid #f0f0f0',
                    fontSize: 12,
                  }}
                >
                  <div style={{ display: 'flex', alignItems: 'center', gap: 10, color: 'rgba(0,0,0,.65)' }}>
                    <span
                      style={{
                        width: 22,
                        height: 22,
                        borderRadius: '50%',
                        background: '#1677ff',
                        color: '#fff',
                        display: 'flex',
                        alignItems: 'center',
                        justifyContent: 'center',
                        fontSize: 11,
                        fontWeight: 600,
                      }}
                    >
                      {idx + 1}
                    </span>
                    <span>{turn.time}</span>
                  </div>
                  <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'flex-end', gap: 8, flexWrap: 'wrap', color: 'rgba(0,0,0,.45)' }}>
                    <span style={{ display: 'inline-flex', alignItems: 'center', gap: 6 }}>
                      {phrase('意图')} <IntentBadge intent={turn.intent} />
                    </span>
                    <span>· <EvidenceValue field={'turn.duration.' + idx} value={turn.durationMs}
                      evidence={turn.fieldEvidence?.duration} missingLabel={phrase('耗时 缺数')} format={v => phrase('耗时 ') + (turn.duration || `${v}ms`)} /></span>
                    {turn.status && (
                      <span>
                        <ExecutionStatusBadge status={turn.status} compact />
                      </span>
                    )}
                  </div>
                </div>

                {/* Turn Body */}
                <div style={{ padding: '16px 20px', display: 'flex', flexDirection: 'column', gap: 12 }}>
                  <SessionBusinessResult turn={turn} />
                  <SessionPresentation turn={turn} />
                  {turn.traceId && (
                    <div
                      style={{
                        display: 'flex',
                        alignItems: 'center',
                        justifyContent: 'space-between',
                        gap: 12,
                        flexWrap: 'wrap',
                        padding: '8px 10px',
                        background: '#f5f8ff',
                        border: '1px solid #d6e4ff',
                        borderRadius: 7,
                        fontSize: 11,
                      }}
                    >
                      <div style={{ display: 'flex', alignItems: 'center', gap: 8, minWidth: 0 }}>
                        <strong style={{ color: '#0958d9' }}>TraceID</strong>
                        <code title={turn.traceId} style={{ color: '#434343', wordBreak: 'break-all' }}>
                          {turn.traceId}
                        </code>
                      </div>
                      {turn.traceId && onTraceClick && (
                        <button
                          type="button"
                          onClick={() => onTraceClick(turn.traceId, {
                            sessionId: session.sessionId,
                            systemKey: session.systemKey,
                            producer: session.producer,
                          })}
                          style={{
                            border: '1px solid #91caff',
                            borderRadius: 6,
                            background: '#fff',
                            color: '#0958d9',
                            padding: '4px 10px',
                            cursor: 'pointer',
                            fontSize: 11,
                            fontWeight: 600,
                          }}
                        >
                          {phrase('查看本轮 Trace →')}
                        </button>
                      )}
                    </div>
                  )}

                  {/* REROUTE 标记 */}
                  {turn.status === 'REROUTE' && (
                    <div
                      style={{
                        display: 'flex',
                        alignItems: 'center',
                        gap: 8,
                        padding: '6px 16px',
                        background: '#fffbe6',
                        borderRadius: 6,
                        fontSize: 12,
                        color: '#faad14',
                        border: '1px dashed #ffe58f',
                      }}
                    >
                      ⚠ {phrase('REROUTE — 低置信度触发二次识别')}
                    </div>
                  )}

                  {/* 用户消息 */}
                  {turn.userMessage && (
                    <ChatBubble
                      role="user"
                      content={maskSensitiveText(turn.userMessage)}
                    />
                  )}

                  {/* AI 回复 */}
                  {turn.aiMessage && (
                    <ChatBubble
                      role="ai"
                      content={maskSensitiveText(turn.aiMessage)}
                      meta={{
                        duration: turn.duration,
                        tokens: <EvidenceValue field={'turn.tokens.' + idx} value={turn.tokens}
                          evidence={turn.fieldEvidence?.tokens} format={v => `${v} tokens`} />,
                        model: turn.model,
                        params: turn.params,
                      }}
                    />
                  )}
                </div>
              </div>
            );
          })}

          {turns.length === 0 && (
            <div style={{ textAlign: 'center', color: 'rgba(0,0,0,.45)', padding: 24 }}>
              {phrase('暂无对话轮次')}
            </div>
          )}

          {/* ── 会话总结 ── */}
          {session.summary && (
            <div
              style={{
                display: 'flex',
                gap: 24,
                padding: '16px 20px',
                background: '#fafafa',
                borderTop: '1px solid #f0f0f0',
                borderRadius: 8,
                fontSize: 13,
              }}
            >
              <SummaryItem label={phrase('意图流')} value={session.summary.intentFlow} bold />
              <SummaryItem label={phrase('域切换')} value={phrase('{0} 次', [session.summary.domainSwitches || 0])} />
              <SummaryItem label={phrase('总耗时')} value={<EvidenceValue field="session.summary.duration"
                value={session.summary.totalDuration} evidence={session.fieldEvidence?.duration} />} bold />
              <SummaryItem label={phrase('总 Token')} value={<EvidenceValue field="session.summary.tokens"
                value={session.summary.totalTokens} evidence={session.fieldEvidence?.tokens} format={v => Number(v).toLocaleString()} />} bold />
            </div>
          )}

          {/* ── 满意度入口 ── */}
          <div
            style={{
              display: 'flex',
              alignItems: 'center',
              justifyContent: 'center',
              gap: 16,
              padding: '16px 0',
              borderTop: '1px solid #f0f0f0',
              marginTop: 16,
            }}
          >
            {submittedRating ? (
              <span style={{ fontSize: 13, color: '#52c41a', fontWeight: 500 }}>
                ✅ {phrase('感谢反馈！评价已提交')}
              </span>
            ) : (
              <>
                <span style={{ fontSize: 13, color: 'rgba(0,0,0,.65)' }}>{phrase('本次会话有帮助吗？')}</span>
                <button
                  onClick={() => handleSatisfaction('like')}
                  disabled={submittingRating || feedbackDisabled}
                  style={{
                    padding: '8px 20px',
                    borderRadius: 6,
                    border: '1px solid #d9d9d9',
                    background: '#fff',
                    cursor: submittingRating ? 'not-allowed' : 'pointer',
                    fontSize: 18,
                    opacity: submittingRating ? 0.5 : 1,
                    transition: 'all .15s',
                  }}
                  onMouseEnter={(e) => {
                    e.currentTarget.style.borderColor = '#1677ff';
                    e.currentTarget.style.color = '#1677ff';
                  }}
                  onMouseLeave={(e) => {
                    e.currentTarget.style.borderColor = '#d9d9d9';
                    e.currentTarget.style.color = '';
                  }}
                >
                  👍
                </button>
                <button
                  onClick={() => handleSatisfaction('dislike')}
                  disabled={submittingRating || feedbackDisabled}
                  style={{
                    padding: '8px 20px',
                    borderRadius: 6,
                    border: '1px solid #d9d9d9',
                    background: '#fff',
                    cursor: submittingRating ? 'not-allowed' : 'pointer',
                    fontSize: 18,
                    opacity: submittingRating ? 0.5 : 1,
                    transition: 'all .15s',
                  }}
                  onMouseEnter={(e) => {
                    e.currentTarget.style.borderColor = '#ff4d4f';
                    e.currentTarget.style.color = '#ff4d4f';
                  }}
                  onMouseLeave={(e) => {
                    e.currentTarget.style.borderColor = '#d9d9d9';
                    e.currentTarget.style.color = '';
                  }}
                >
                  👎
                </button>
              </>
            )}
          </div>
          {feedbackDisabled && !submittedRating && <div style={{ textAlign: 'center', color: '#666' }}>当前会话暂不可评价，请确认完整身份与权限。</div>}
          {ratingError && <div role="alert" style={{ textAlign: 'center', color: '#cf1322' }}>{ratingError}</div>}
        </div>
      </div>
    </div>
  );
}

/* ── 辅助组件 ── */

function headerTraceIds(session) {
  const ids = [];
  if (session?.traceId) ids.push(session.traceId);
  for (const id of session?.linkedTraceIds || []) {
    if (id && !ids.includes(id)) ids.push(id);
  }
  for (const turn of session?.turns || []) {
    if (turn?.traceId && !ids.includes(turn.traceId)) ids.push(turn.traceId);
  }
  return ids;
}

function IntentBadge({ intent }) {
  const map = {
    TRANSFER: { bg: '#f9f0ff', color: '#722ed1', border: '#d3adf7' },
    WEALTH: { bg: '#f9f0ff', color: '#722ed1', border: '#d3adf7' },
    BILL_QUERY: { bg: '#e6f4ff', color: '#1677ff', border: '#91caff' },
    CHAT: { bg: '#e6f4ff', color: '#1677ff', border: '#91caff' },
    ORCHESTRATION: { bg: '#fff0f6', color: '#c41d7f', border: '#ffadd2' },
    FOLLOW_UP: { bg: '#f6ffed', color: '#52c41a', border: '#b7eb8f' },
  };
  const upper = typeof intent === 'string' ? intent.toUpperCase() : '';
  const meta = map[upper]
    || (upper.startsWith('WEALTH') || upper.startsWith('TRANSFER') ? map.WEALTH
      : (upper.startsWith('BILL') || upper.startsWith('ACCOUNT') ? map.BILL_QUERY
        : { bg: '#f5f5f5', color: 'rgba(0,0,0,.65)', border: '#d9d9d9' }));
  return (
    <span
      style={{
        display: 'inline-flex',
        alignItems: 'center',
        gap: 4,
        padding: '2px 8px',
        borderRadius: 4,
        fontSize: 12,
        fontWeight: 500,
        background: meta.bg,
        color: meta.color,
        border: `1px solid ${meta.border}`,
      }}
    >
      {intent || '-'}
    </span>
  );
}

function MetaItem({ icon, label, bold = false }) {
  return (
    <div style={{ display: 'flex', alignItems: 'center', gap: 6, fontSize: 13, color: 'rgba(0,0,0,.65)' }}>
      <span>{icon}</span>
      {bold ? <strong style={{ color: 'rgba(0,0,0,.88)' }}>{label}</strong> : <span>{label}</span>}
    </div>
  );
}

function SummaryItem({ label, value, bold = false }) {
  return (
    <div>
      <span style={{ color: 'rgba(0,0,0,.45)', fontSize: 12 }}>{label}</span>
      <span style={{ fontWeight: bold ? 600 : 400, marginLeft: 6 }}>{value}</span>
    </div>
  );
}

export default SessionDetailModal;
