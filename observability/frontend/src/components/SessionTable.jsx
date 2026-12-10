import React from 'react';
import { formatBeijingTime } from '../utils/time';
import { useI18n } from '../i18n/I18nProvider';
import { phrase } from '../i18n/phrases';

/**
 * SessionTable — 会话列表表格
 *
 * 列: Session ID · User ID · 渠道 · 归属(systemKey/producer) · 时间 · 时长 · 轮次 · 执行智能体(→分隔) · Token · 会话状态 · 操作
 *
 * Props:
 * - sessions: 会话数组
 * - onViewSession: (session) => void 查看回放回调（整行，含 systemKey/producer 三元组）
 * - loading: boolean
 */
const STATUS_META = {
  completed: { label: '正常', color: '#52c41a', bg: '#f6ffed', border: '#b7eb8f' },
  active: { label: '正常', color: '#52c41a', bg: '#f6ffed', border: '#b7eb8f' },
  error: { label: '异常', color: '#ff4d4f', bg: '#fff2f0', border: '#ffccc7' },
  slow: { label: '偏慢', color: '#faad14', bg: '#fffbe6', border: '#ffe58f' },
  cancelled: { label: '已取消', color: '#595959', bg: '#fafafa', border: '#d9d9d9' },
  waiting_user: { label: '等待用户补充', color: '#ad6800', bg: '#fffbe6', border: '#ffe58f' },
  unknown: { label: '未知', color: '#595959', bg: '#fafafa', border: '#d9d9d9' },
};

const INTENT_BADGE = {
  TRANSFER: { bg: '#f9f0ff', color: '#722ed1', border: '#d3adf7' },
  WEALTH: { bg: '#f9f0ff', color: '#722ed1', border: '#d3adf7' },
  BILL_QUERY: { bg: '#e6f4ff', color: '#1677ff', border: '#91caff' },
  CHAT: { bg: '#e6f4ff', color: '#1677ff', border: '#91caff' },
  ORCHESTRATION: { bg: '#fff0f6', color: '#c41d7f', border: '#ffadd2' },
};

const TH_STYLE = {
  textAlign: 'left',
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
};

const MONO_STYLE = {
  fontFamily: '"JetBrains Mono", "SF Mono", Consolas, monospace',
  fontSize: 12,
};

function cellText(value) {
  if (value == null || value === '') return '-';
  return String(value);
}

function SessionTable({ sessions = [], onViewSession, loading }) {
  useI18n();
  if (loading && sessions.length === 0) {
    return (
      <div style={{ padding: 24, textAlign: 'center', color: 'rgba(0,0,0,.45)' }}>
        {phrase('加载中...')}
      </div>
    );
  }

  if (sessions.length === 0) {
    return (
      <div style={{ padding: 24, textAlign: 'center', color: 'rgba(0,0,0,.45)' }}>
        {phrase('暂无会话数据')}
      </div>
    );
  }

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
          <col style={{ width: '14%' }} />
          <col style={{ width: '11%' }} />
          <col style={{ width: '6%' }} />
          <col style={{ width: '13%' }} />
          <col style={{ width: '12%' }} />
          <col style={{ width: '7%' }} />
          <col style={{ width: '5%' }} />
          <col style={{ width: '12%' }} />
          <col style={{ width: '5%' }} />
          <col style={{ width: '7%' }} />
          <col style={{ width: '8%' }} />
        </colgroup>
        <thead>
          <tr>
            <th style={TH_STYLE}>Session ID</th>
            <th style={TH_STYLE}>User ID</th>
            <th style={TH_STYLE}>{phrase('渠道')}</th>
            <th style={TH_STYLE}>{phrase('归属')}</th>
            <th style={TH_STYLE}>{phrase('时间')}</th>
            <th style={TH_STYLE}>{phrase('时长')}</th>
            <th style={TH_STYLE}>{phrase('轮次')}</th>
            <th style={TH_STYLE}>{phrase('执行智能体')}</th>
            <th style={TH_STYLE}>Token</th>
            <th style={TH_STYLE}>{phrase('会话状态')}</th>
            <th style={{ ...TH_STYLE, overflow: 'visible', textOverflow: 'clip' }}>{phrase('操作')}</th>
          </tr>
        </thead>
        <tbody>
          {sessions.map((s) => (
            <tr
              key={JSON.stringify([s.systemKey ?? null, s.producer ?? null, s.sessionId])}
              style={{ cursor: 'pointer' }}
              onMouseEnter={(e) => { e.currentTarget.style.background = '#fafafa'; }}
              onMouseLeave={(e) => { e.currentTarget.style.background = 'transparent'; }}
            >
              <td style={TD_STYLE} title={cellText(s.sessionId)}>
                <span
                  style={{ ...MONO_STYLE, color: '#1677ff', cursor: 'pointer' }}
                  onClick={() => onViewSession(s)}
                >
                  {cellText(s.sessionId)}
                </span>
              </td>
              <td style={TD_STYLE} title={cellText(s.userId)}>
                <span style={MONO_STYLE}>{cellText(s.userId)}</span>
              </td>
              <td style={TD_STYLE}>{cellText(s.channel)}</td>
              <td style={TD_STYLE} title={s.systemKey ? `${s.systemKey} / ${s.producer || ''}`.trim() : undefined}>
                <span
                  data-testid="session-attribution"
                  style={{ display: 'inline-flex', flexDirection: 'column', alignItems: 'flex-start', gap: 4, minWidth: 0, maxWidth: '100%' }}
                >
                  {s.systemKey ? (
                    <span style={{ ...MONO_STYLE, whiteSpace: 'normal', overflowWrap: 'anywhere', maxWidth: '100%' }}>{s.systemKey}</span>
                  ) : '-'}
                  {s.systemKey && s.producer ? (
                    <span
                      title={s.producer}
                      style={{
                        padding: '1px 6px',
                        borderRadius: 4,
                        fontSize: 11,
                        whiteSpace: 'normal',
                        overflowWrap: 'anywhere',
                        maxWidth: '100%',
                        boxSizing: 'border-box',
                        background: '#f6ffed',
                        color: '#389e0d',
                        border: '1px solid #b7eb8f',
                      }}
                    >
                      {s.producer}
                    </span>
                  ) : null}
                </span>
              </td>
              <td style={TD_STYLE}>{formatBeijingTime(s.time) || '-'}</td>
              <td style={TD_STYLE}>{formatDuration(s.duration)}</td>
              <td style={{ ...TD_STYLE, fontFamily: MONO_STYLE.fontFamily }}>{s.rounds ?? '-'}</td>
              <td style={TD_STYLE} title={(dedupAgents(s.agents) || []).join(' → ')}>
                <span style={{ fontSize: 13 }}>
                  {(dedupAgents(s.agents) || []).join(' → ') || '-'}
                </span>
              </td>
              <td style={{ ...TD_STYLE, ...MONO_STYLE }}>
                {s.tokens != null ? Number(s.tokens).toLocaleString() : '-'}
              </td>
              <td style={TD_STYLE}>
                <StatusBadge status={s.status} />
              </td>
              <td style={{ ...TD_STYLE, overflow: 'visible', textOverflow: 'clip' }}>
                <span
                  onClick={(e) => { e.stopPropagation(); onViewSession(s); }}
                  style={{ color: '#1677ff', cursor: 'pointer', fontSize: 13, whiteSpace: 'nowrap' }}
                >
                  {phrase('查看')}
                </span>
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

function IntentBadge({ intent }) {
  const meta = INTENT_BADGE[intent] || { bg: '#f5f5f5', color: 'rgba(0,0,0,.65)', border: '#d9d9d9' };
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

function StatusBadge({ status }) {
  useI18n();
  const meta = STATUS_META[status] || STATUS_META.unknown;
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
      <span
        style={{
          width: 6,
          height: 6,
          borderRadius: '50%',
          display: 'inline-block',
          background: meta.color,
        }}
      />
      {phrase(meta.label)}
    </span>
  );
}

function formatDuration(ms) {
  if (ms == null) return '-';
  if (typeof ms === 'string') return ms;
  // 20260828: 单位统一为秒、保留一位小数（数据源已毫秒化 duration_ms），
  // 毫秒数据源根除"0ms/0s"误导；0 兜底为秒语义。
  if (ms <= 0) return '0.0s';
  const s = ms / 1000;
  if (s < 60) return `${s.toFixed(1)}s`;
  const m = Math.floor(s / 60);
  const rs = Math.round(s % 60);
  return `${m}m ${rs}s`;
}

function dedupAgents(agents) {
  if (!agents || agents.length === 0) return [];
  const result = [agents[0]];
  for (let i = 1; i < agents.length; i++) {
    if (agents[i] !== agents[i - 1]) {
      result.push(agents[i]);
    }
  }
  return result;
}


export default React.memo(SessionTable);
