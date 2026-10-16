import React from 'react';
import { maskSensitiveText } from '../utils/observabilityView';

const scalar = value => typeof value === 'string' || typeof value === 'number' ? maskSensitiveText(value) : '-';

/** Existing reliable references only. Order is display order, never an inferred causal edge. */
export default function SessionContextChain({ chain }) {
  const rows = Array.isArray(chain) ? chain.filter(row => row && typeof row === 'object' && !Array.isArray(row)) : [];
  if (rows.length === 0) return null;
  return <section aria-label="上下文因果" style={{ background:'#fff', borderRadius:8, padding:16, marginBottom:16, overflowWrap:'anywhere' }}>
    <div style={{ fontSize:13, fontWeight:600, marginBottom:10 }}>上下文因果</div>
    <ol style={{ margin:0, paddingLeft:20 }}>
      {rows.map((item,index)=><li key={`${scalar(item.eventId)}:${index}`} style={{fontSize:12,marginBottom:6,fontFamily:'"JetBrains Mono",monospace'}}>
        {scalar(item.eventType)} · 版本 {scalar(item.contextVersion)} · epoch {scalar(item.epoch)}
        {typeof item.causedByEventId === 'string' && item.causedByEventId ? ` · 引用 ${scalar(item.causedByEventId)}` : ''}
        {typeof item.turnId === 'string' && item.turnId ? ` · 轮次 ${scalar(item.turnId)}` : ''}
      </li>)}
    </ol>
  </section>;
}
