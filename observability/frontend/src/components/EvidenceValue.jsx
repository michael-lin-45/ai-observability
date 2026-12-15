import React from 'react';
import { phrase } from '../i18n/phrases';

const REASONS = {
  SAMPLE_NOT_RECEIVED: '样本未收到', UPSTREAM_SIGNAL_ABSENT: '上游未提供该信号',
  CHANNEL_NOT_BUILT: '采集通道未构建', QUERY_NOT_CONNECTED: '查询未接通',
  DEFINITION_NOT_PUBLISHED: '定义未发布', PRICING_NOT_IMPLEMENTED: '成本换算未实现',
  UNDECLARED: '来源未声明', TRACE_LINK_NOT_PROVIDED: 'Trace 关联未提供',
};
const STATES = new Set(['NOT_IMPLEMENTED', 'NOT_RECEIVED', 'WAITING_SOURCE']);

/** A missing observation is never a measured zero. Actual observations win over declarations. */
export default function EvidenceValue({ value, evidence, field, format = String, missingLabel,
  missingState = 'NOT_RECEIVED', reason = 'SAMPLE_NOT_RECEIVED' }) {
  const observed = typeof value === 'number' ? Number.isFinite(value)
    : typeof value === 'string' && !['', '缺数', '—', '-'].includes(value.trim());
  if (observed) return <span data-testid={'evidence-' + field}>{format(value)}</span>;
  const state = STATES.has(evidence?.status) ? evidence.status : missingState;
  const why = Object.hasOwn(REASONS, evidence?.reason) ? evidence.reason
    : Object.hasOwn(REASONS, reason) ? reason : 'SAMPLE_NOT_RECEIVED';
  return <span data-testid={'evidence-' + field} data-evidence-state={state} data-evidence-reason={why}
    style={{ display: 'inline-flex', gap: 5, alignItems: 'center', flexWrap: 'wrap', fontSize: 11 }}>
    {missingLabel && <span>{missingLabel}</span>}
    <span style={{ border: '1px solid #d9d9d9', borderRadius: 4, padding: '0 4px' }}>{state}</span>
    <span>{phrase(REASONS[why])}</span>
  </span>;
}
