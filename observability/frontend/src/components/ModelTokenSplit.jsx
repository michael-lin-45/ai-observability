import React from 'react';
import { phrase } from '../i18n/phrases';

export function sessionSplit(turns, total) {
  if (!turns.length || turns.some(t => !t.modelTokenSplit || t.tokens !== t.modelTokenSplit.total)) return null;
  const control = turns.reduce((n, t) => n + t.modelTokenSplit.control, 0);
  const business = turns.reduce((n, t) => n + t.modelTokenSplit.business, 0);
  return control + business === total ? { control, business, total } : null;
}

export default function ModelTokenSplit({ value, scope }) {
  if (!value || ![value.control, value.business, value.total].every(v => Number.isSafeInteger(v) && v >= 0)
    || value.control + value.business !== value.total) return null;
  const fmt = n => n.toLocaleString();
  return (
    <span data-testid={scope + '-token-split'} style={{
      display:'inline-flex', gap:'4px 12px', flexWrap:'wrap', alignItems:'baseline',
      color:scope === 'trace' ? '#f4f8ff' : '#17395f',
      fontSize:13, lineHeight:1.6, fontVariantNumeric:'tabular-nums',
    }}>
      {scope !== 'session' && <strong>{phrase('整轮')} {fmt(value.total)} Token</strong>}
      <span>{phrase('中控')} <b>{fmt(value.control)}</b></span>
      <span>{phrase('业务模型')} <b>{fmt(value.business)}</b></span>
    </span>
  );
}
