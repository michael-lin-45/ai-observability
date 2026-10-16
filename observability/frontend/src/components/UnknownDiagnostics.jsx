import React, { useEffect, useState } from 'react';
import { fetchUnknownObservations } from '../api/client';
import { useAuth } from '../security/AuthContext';
import { maskSensitiveText } from '../utils/observabilityView';

const COUNT_KEYS = ['span_count', 'log_count', 'rejection_rows', 'rejection_attempts'];
const count = value => Number.isSafeInteger(value) && value >= 0;
const valid = value => value?.scope === 'UNATTRIBUTED_ONLY' && value?.snapshot === 'PERSISTED_ONLY'
  && COUNT_KEYS.every(key => count(value.summary?.[key])) && Array.isArray(value.top) && value.top.length <= 100
  && value.top.every(row => typeof row.source_name === 'string' && typeof row.reason === 'string'
    && count(row.count) && typeof row.first_seen_at === 'string' && typeof row.last_seen_at === 'string');
const REASONS = { UNCLASSIFIED_KEY: '未分类属性键', UNMAPPED: '未映射指标', UNREGISTERED_SYSTEM: '来源未登记' };

/** Kept separate from business scope: this authority grants aggregates, never UNKNOWN rows. */
export default function UnknownDiagnostics() {
  const auth = useAuth();
  if (auth.status !== 'authenticated' || !auth.permissions?.includes('OBS_ADMIN_DIAGNOSTICS')) return null;
  return <DiagnosticSnapshot key={`${auth.user?.id ?? ''}:${auth.user?.authVersion ?? ''}`} />;
}

function DiagnosticSnapshot() {
  const [open, setOpen] = useState(false);
  const [state, setState] = useState({ loading: false, error: false, value: null });
  useEffect(() => {
    const controller = new AbortController();
    let active = true;
    setState({ loading: open, error: false, value: null });
    if (open) {
      fetchUnknownObservations({ signal: controller.signal }).then(value => {
        if (!valid(value)) throw new Error('INVALID_DIAGNOSTIC_SNAPSHOT');
        if (active && !controller.signal.aborted) setState({ loading: false, error: false, value });
      }).catch(() => {
        if (active && !controller.signal.aborted) setState({ loading: false, error: true, value: null });
      });
    }
    return () => { active = false; controller.abort(); };
  }, [open]);
  const value = state.value;
  return <details data-testid="unknown-diagnostics" onToggle={event => setOpen(event.currentTarget.open)}
    style={{ marginBottom: 12, padding: '8px 12px', background: '#fffbe6', border: '1px solid #ffe58f', borderRadius: 8, overflowWrap: 'anywhere' }}>
    <summary style={{ cursor: 'pointer', fontWeight: 600 }}>管理员诊断 · UNKNOWN（未归属观测）</summary>
    {open && <>
      <p>仅持久快照，不含尚未落库的拒收计数；UNKNOWN 不是可授权业务系统，汇总不代表上游健康。</p>
      {state.loading ? <p role="status">正在读取诊断…</p> : state.error ? <p role="alert">诊断暂不可用</p> : value && <>
        <p>Span：{value.summary.span_count} · 日志：{value.summary.log_count} · 拒收种类：{value.summary.rejection_rows} · 拒收次数：{value.summary.rejection_attempts}</p>
        <h4>被拒名称 / 属性键 Top-N</h4>
        {value.top.length === 0 ? <p>没有持久拒收记录（不代表没有待落库数据）</p> :
          <div style={{ overflowX: 'auto' }}><table style={{ width: '100%', textAlign: 'left', tableLayout: 'fixed' }}>
            <thead><tr><th>被拒名称 / 属性键</th><th>原因</th><th>次数</th><th>首次 / 末次</th></tr></thead>
            <tbody>{value.top.map((row, index) => <tr key={index}>
              <td>{maskSensitiveText(row.source_name)}</td>
              <td>{REASONS[row.reason] || maskSensitiveText(row.reason)}</td><td>{row.count}</td>
              <td>{row.first_seen_at}<br />{row.last_seen_at}</td>
            </tr>)}</tbody>
          </table></div>}
      </>}
    </>}
  </details>;
}
