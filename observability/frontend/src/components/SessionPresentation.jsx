import React from 'react';
import { normalizePresentation } from '../api/normalizers';

/** Renders the governed THINK/BODY timing projection; never the raw reasoning text. */
export default function SessionPresentation({ turn }) {
  const presentation = normalizePresentation(turn);
  if (!presentation) return null;
  return <section aria-label="思考与正文时序" style={{ marginTop: 10, padding: '10px 12px', border: '1px solid #e2d9ec', borderRadius: 6, background: '#fbfaff', fontSize: 12 }}>
    <div style={{ fontWeight: 600 }}>思考与正文时序（安全摘要，非完整推理原文）</div>
    {presentation.segments.map((segment, index) => <div key={index} style={{ marginTop: 6 }}>
      {segment.kind === 'THINK'
        ? `独立思考 · ${segment.offsetMs} ms · ${segment.summary}`
        : `正文首字 · ${segment.offsetMs} ms`}
    </div>)}
    {presentation.firstBodyMs != null && <div style={{ marginTop: 6 }}>
      正文首字：{presentation.firstBodyMs < 1 ? '小于1 ms' : `${presentation.firstBodyMs} ms`}
    </div>}
    {presentation.truncated && <div style={{ marginTop: 6, color: '#8c6c24' }}>
      思考事件较多，已合并展示{presentation.thinkEvents != null ? `（${presentation.thinkEvents} 段）` : ''}
    </div>}
  </section>;
}
