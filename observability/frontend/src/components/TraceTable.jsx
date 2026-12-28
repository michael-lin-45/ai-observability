import React from 'react';
import { formatBeijingTime } from '../utils/time';
import { useI18n } from '../i18n/I18nProvider';
import { difySourceStatus, difyWorkflowLabel } from '../utils/difyPresentation';
import { phrase } from '../i18n/phrases';

/**
 * TraceTable — 链路追踪列表
 *
 * 列: Trace ID · Session ID · User ID · 意图(Badge) · Agents路径 · 耗时 · 首响应耗时 · Token · 状态 · 查看详情
 *
 * Props:
 * - traces: 链路数组
 * - onViewDetail: (trace) => void
 * - loading: boolean
 */
const INTENT_BADGE = {
  TRANSFER: { bg: '#f9f0ff', color: '#722ed1', border: '#d3adf7' },
  WEALTH: { bg: '#fffbe6', color: '#faad14', border: '#ffe58f' },
  BILL_QUERY: { bg: '#e6f4ff', color: '#1677ff', border: '#91caff' },
  BILL: { bg: '#e6f4ff', color: '#1677ff', border: '#91caff' },
  CHAT: { bg: '#e6f4ff', color: '#1677ff', border: '#91caff' },
  SWITCH: { bg: '#fff7e6', color: '#d46b08', border: '#ffd591' },
  FOLLOW: { bg: '#e6fffb', color: '#08979c', border: '#87e8de' },
  FOLLOW_UP: { bg: '#e6fffb', color: '#08979c', border: '#87e8de' },
  CANCEL: { bg: '#fff1f0', color: '#cf1322', border: '#ffa39e' },
  UNSUPPORTED: { bg: '#f5f5f5', color: 'rgba(0,0,0,.65)', border: '#d9d9d9' },
  ORCHESTRATION: { bg: '#fff0f6', color: '#c41d7f', border: '#ffadd2' },
};

const STATUS_META = {
  UNSET: { label: '未知', color: '#595959', bg: '#fafafa', border: '#d9d9d9' },
  WAITING_USER: { label: '等待用户补充', color: '#874d00', bg: '#fffbe6', border: '#ffe58f' },
  CANCELLED: { label: '已取消', color: '#595959', bg: '#fafafa', border: '#d9d9d9' },
  OK: { label: '正常', color: '#52c41a', bg: '#f6ffed', border: '#b7eb8f' },
  ERR: { label: '异常', color: '#ff4d4f', bg: '#fff2f0', border: '#ffccc7' },
  SLOW: { label: '偏慢', color: '#faad14', bg: '#fffbe6', border: '#ffe58f' },
  ERROR: { label: '异常', color: '#ff4d4f', bg: '#fff2f0', border: '#ffccc7' },
};

const TH_STYLE = {
  textAlign: 'center',
  padding: '10px 8px',
  background: '#fafafa',
  borderBottom: '1px solid #f0f0f0',
  fontWeight: 600,
  color: 'rgba(0,0,0,.65)',
  whiteSpace: 'nowrap',
  fontSize: 13,
  overflow: 'hidden',
  textOverflow: 'ellipsis',
};

const TD_STYLE = {
  padding: '10px 8px',
  borderBottom: '1px solid #f0f0f0',
  fontSize: 13,
  overflow: 'hidden',
  textOverflow: 'ellipsis',
  whiteSpace: 'nowrap',
  textAlign: 'center',
};

const MONO_STYLE = {
  fontFamily: '"JetBrains Mono", "SF Mono", Consolas, monospace',
  fontSize: 12,
};

function cellText(value) {
  if (value == null || value === '') return '-';
  return String(value);
}

function TraceMeasure({ value, unavailable, reason, children }) {
  return value != null ? children
    : <span title={reason || phrase('未采集')}>{phrase(unavailable ? '不可用' : '未采集')}</span>;
}

function TraceTable({ traces = [], onViewDetail, loading }) {
  useI18n();
  if (loading && traces.length === 0) {
    return (
      <div style={{ padding: 24, textAlign: 'center', color: 'rgba(0,0,0,.45)' }}>
        {phrase('加载中...')}
      </div>
    );
  }

  if (traces.length === 0) {
    return (
      <div style={{ padding: 24, textAlign: 'center', color: 'rgba(0,0,0,.45)' }}>
        {phrase('暂无 Trace 数据')}
      </div>
    );
  }

  const hasWorkflows = traces.some(trace => trace.difyWorkflow === true);
  const onlyWorkflows = hasWorkflows && traces.every(trace => trace.difyWorkflow === true);
  const category = phrase(onlyWorkflows ? '来源' : hasWorkflows ? '意图 / 来源' : '意图');
  const subject = onlyWorkflows ? phrase('工作流') : hasWorkflows ? phrase('Agents / 工作流') : 'Agents';
  const firstTiming = onlyWorkflows ? phrase('模型首 Token 时延')
    : hasWorkflows ? phrase('首响应 / 首 Token') : phrase('首响应耗时');

  return (
    <div style={{ position: 'relative', overflowX: 'hidden', width: '100%' }}>
      {loading && (
        <div
          role="status"
          style={{
            position: 'absolute',
            inset: 0,
            background: 'rgba(255,255,255,.65)',
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'center',
            color: 'rgba(0,0,0,.65)',
            fontSize: 13,
            zIndex: 1,
          }}
        >
          {phrase('加载中...')}
        </div>
      )}
      <table style={{ width: '100%', tableLayout: 'fixed', borderCollapse: 'collapse', fontSize: 13 }}>
        <colgroup>
          <col style={{ width: '12%' }} />
          <col style={{ width: '13%' }} />
          <col style={{ width: '9%' }} />
          <col style={{ width: '8%' }} />
          <col style={{ width: '12%' }} />
          <col style={{ width: '13%' }} />
          <col style={{ width: '7%' }} />
          <col style={{ width: '9%' }} />
          <col style={{ width: '6%' }} />
          <col style={{ width: '6%' }} />
          <col style={{ width: '5%' }} />
        </colgroup>
        <thead>
          <tr>
            <th style={TH_STYLE}>TraceID</th>
            <th style={TH_STYLE}>{phrase('时间')}</th>
            <th style={TH_STYLE}>Session</th>
            <th style={TH_STYLE}>User</th>
            <th style={TH_STYLE}>{category}</th>
            <th style={TH_STYLE}>{subject}</th>
            <th style={TH_STYLE}>{phrase(onlyWorkflows ? '全链路耗时' : '耗时')}</th>
            <th style={TH_STYLE} title={firstTiming}>{firstTiming}</th>
            <th style={TH_STYLE}>Token</th>
            <th style={TH_STYLE}>{phrase(onlyWorkflows ? '技术状态' : '状态')}</th>
            <th style={TH_STYLE}>{phrase('操作')}</th>
          </tr>
        </thead>
        <tbody>
          {traces.map((t, idx) => {
            const isDify = t.difyWorkflow === true;
            const name = isDify ? difyWorkflowLabel(t) : formatAgentChain(t.agentChain);
            const source = isDify ? difySourceStatus(t.workflowStatus) : null;
            return (
            <tr
              key={t.traceId || idx}
              style={{ cursor: 'pointer' }}
              onClick={() => onViewDetail(t)}
              onMouseEnter={(e) => { e.currentTarget.style.background = '#fafafa'; }}
              onMouseLeave={(e) => { e.currentTarget.style.background = 'transparent'; }}
            >
              <td style={TD_STYLE} title={cellText(t.traceId)}>
                <span style={{ ...MONO_STYLE, color: '#1677ff', fontSize: 11 }}>
                  {cellText(t.traceId)}
                </span>
                {t.systemKey && (
                  <div aria-label={`系统归属：${t.systemKey}`} title={t.systemKey} style={{ fontSize: 10, color: '#595959', overflow: 'hidden', textOverflow: 'ellipsis' }}>
                    {t.systemKey}
                  </div>
                )}
              </td>
              <td
                style={{ ...TD_STYLE, ...MONO_STYLE, fontSize: 11 }}
                title={formatBeijingTime(t.timestamp)}
              >
                {formatBeijingTime(t.timestamp)}
              </td>
              <td style={TD_STYLE} title={cellText(t.sessionId)}>
                <span style={{ ...MONO_STYLE, fontSize: 11 }}>{isDify && !t.sessionId ? phrase('未提供') : cellText(t.sessionId)}</span>
              </td>
              <td style={TD_STYLE} title={cellText(t.userId)}>
                <span style={{ ...MONO_STYLE, fontSize: 11 }}>{isDify && !t.userId ? phrase('未提供') : cellText(t.userId)}</span>
              </td>
              <td style={TD_STYLE}>
                <IntentBadge intent={isDify ? phrase('Dify 工作流') : t.intentSequence || t.intent} />
              </td>
              <td style={TD_STYLE} title={name}>
                {/* 整行可点开链路详情：Agents 用蓝色示意可交互（与 TraceID 链接同色） */}
                <span style={{ ...MONO_STYLE, fontSize: 11, color: '#1677ff' }}>{name}</span>
              </td>
              <td style={{ ...TD_STYLE, ...MONO_STYLE, fontSize: 11 }}>
                {isDify
                  ? <TraceMeasure value={t.durationStatus === 'UNAVAILABLE' ? null : t.durationMs}
                      unavailable={t.durationStatus === 'UNAVAILABLE'} reason={t.durationReason}>
                      {formatMs(t.durationMs)}
                    </TraceMeasure>
                  : t.durationStatus === 'UNAVAILABLE'
                    ? <span title={t.durationReason || 'WAITING_SOURCE'}>{phrase('不可用')}</span>
                    : formatMs(t.durationMs)}
              </td>
              <td style={{ ...TD_STYLE, ...MONO_STYLE, fontSize: 11, color: '#722ed1' }}>
                {isDify
                  ? <TraceMeasure value={t.ttftMs}>{formatMs(t.ttftMs)}</TraceMeasure>
                  : formatMs(t.ttftMs)}
              </td>
              <td style={{ ...TD_STYLE, ...MONO_STYLE, fontSize: 11 }}>
                {t.tokenTotal != null ? formatK(t.tokenTotal) : isDify ? phrase('未采集') : '-'}
              </td>
              <td style={TD_STYLE}>
                {source && (
                  <div title={source.raw} aria-label={`${phrase('原生运行状态')} · ${source.label}`}
                    style={{ color: source.cls === 'ok' ? '#237804' : source.cls === 'tvd-chip-err' ? '#b42318' : '#594214', fontWeight: 600 }}>
                    {source.label}
                  </div>
                )}
                {(!isDify || (t.statusCode && t.statusCode !== 'UNSET' && t.statusCode !== 'UNKNOWN')) && (
                  <StatusBadge status={t.statusCode} retryRecovered={t.retryRecovered === true}
                    label={isDify ? phrase('技术状态') : undefined} />
                )}
              </td>
              <td style={TD_STYLE}>
                <button type="button"
                  data-testid="trace-open-detail"
                  data-trace-id={t.traceId}
                  onClick={(e) => { e.stopPropagation(); onViewDetail(t); }}
                  style={{ color: '#1677ff', cursor: 'pointer', fontSize: 13, border: 0, background: 'none', padding: 0, fontFamily: 'inherit' }}
                >
                  {phrase('查看')}
                </button>
              </td>
            </tr>
            );
          })}
        </tbody>
      </table>
    </div>
  );
}

function IntentBadge({ intent }) {
  const raw = intent == null || intent === '' ? '-' : String(intent);
  const parts = raw.split(/\s*->\s*/).filter(Boolean);
  if (parts.length <= 1) {
    const meta = INTENT_BADGE[raw] || { bg: '#f5f5f5', color: 'rgba(0,0,0,.65)', border: '#d9d9d9' };
    return (
      <span
        title={raw}
        style={{
          display: 'inline-block',
          padding: '2px 8px',
          borderRadius: 4,
          fontSize: 10,
          fontWeight: 600,
          background: meta.bg,
          color: meta.color,
          border: `1px solid ${meta.border}`,
          textAlign: 'center',
        }}
      >
        {raw}
      </span>
    );
  }
  return (
    <span title={raw} style={{ display: 'inline-flex', alignItems: 'center', gap: 2, flexWrap: 'wrap', justifyContent: 'center' }}>
      {parts.map((p, i) => {
        const meta = INTENT_BADGE[p] || { bg: '#f5f5f5', color: 'rgba(0,0,0,.65)', border: '#d9d9d9' };
        return (
          <span key={`${p}-${i}`} style={{ display: 'inline-flex', alignItems: 'center', gap: 2 }}>
            {i > 0 && <span style={{ color: 'rgba(0,0,0,.35)', fontSize: 10 }}>→</span>}
            <span
              style={{
                display: 'inline-block',
                padding: '1px 6px',
                borderRadius: 4,
                fontSize: 10,
                fontWeight: 600,
                background: meta.bg,
                color: meta.color,
                border: `1px solid ${meta.border}`,
              }}
            >
              {p}
            </span>
          </span>
        );
      })}
    </span>
  );
}

function StatusBadge({ status, retryRecovered = false, label }) {
  useI18n();
  const meta = STATUS_META[status] || STATUS_META.UNSET;
  const recovered = retryRecovered && status === 'OK';
  return (
    <span
      aria-label={label ? `${label} · ${phrase(meta.label)}` : undefined}
      title={label ? `${label} · ${phrase(meta.label)}`
        : recovered ? phrase('最终请求成功，但存在失败重试') : phrase(meta.label)}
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
      <span style={{ width: 6, height: 6, borderRadius: '50%', display: 'inline-block', background: meta.color }} />
      <span>{phrase(meta.label)}</span>
      {recovered && <span aria-label={phrase('已重试恢复')} title={phrase('已重试恢复')} style={{ color: '#fa8c16', fontWeight: 700 }}>↻</span>}
    </span>
  );
}

function shortId(id) {
  if (!id) return '-';
  return id.length > 8 ? id.substring(0, 8) + '…' : id;
}

function formatMs(ms) {
  if (ms == null) return '-';
  if (ms >= 1000) return (ms / 1000).toFixed(1) + 's';
  return ms + 'ms';
}

function formatK(n) {
  if (n >= 1000) return (n / 1000).toFixed(1) + 'k';
  return String(n);
}

function formatAgentChain(chain) {
  if (!chain || chain === 'N/A') return '-';
  if (chain.includes('+')) return chain;
  return dedupAgentChain(chain);
}

function dedupAgentChain(chain) {
  if (!chain || chain === 'N/A') return '-';
  const parts = chain.split(/\s*→\s*/);
  if (parts.length <= 1) return chain;
  const result = [parts[0]];
  for (let i = 1; i < parts.length; i++) {
    if (parts[i] !== parts[i - 1]) {
      result.push(parts[i]);
    }
  }
  return result.join(' → ');
}


export default React.memo(TraceTable);
