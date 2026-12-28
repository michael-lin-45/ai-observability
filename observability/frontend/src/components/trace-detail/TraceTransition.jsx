import React, { useEffect, useState } from 'react';
import { phrase } from '../../i18n/phrases';

// A single navigation hand-off, never a reusable detail cache. No storage or URL payload.
let handoff;
export function stageTrace(key, detail) {
  const item = { key, detail };
  handoff = item;
  setTimeout(() => { if (handoff === item) handoff = undefined; }, 1500);
}
export function takeTrace(key) {
  const item = handoff;
  handoff = undefined;
  return item?.key === key ? item.detail : null;
}
export function traceKey(generation, system, traceId, sessionId) {
  return JSON.stringify([generation, system || null, traceId, sessionId]);
}
export default function TraceTransition({ active }) {
  const [slow, setSlow] = useState(false);
  useEffect(() => {
    if (!active) { setSlow(false); return; }
    const timer = setTimeout(() => setSlow(true), 350);
    return () => clearTimeout(timer);
  }, [active]);
  return active && slow ? <div role="status" style={{position:'fixed',top:16,left:'50%',transform:'translateX(-50%)',
    zIndex:5000,background:'#16365d',color:'#fff',padding:'7px 16px',borderRadius:18,pointerEvents:'none',fontSize:13}}>
    {phrase('正在加载链路详情…')}
  </div> : null;
}
