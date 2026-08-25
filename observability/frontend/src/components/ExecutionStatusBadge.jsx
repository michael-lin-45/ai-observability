import React from 'react';
import { getExecutionStatusMeta } from '../utils/observabilityView';

function ExecutionStatusBadge({ status, compact = false }) {
  const meta = getExecutionStatusMeta(status);
  return (
    <span
      data-status-tone={meta.tone}
      title={meta.status}
      style={{
        display: 'inline-flex',
        alignItems: 'center',
        gap: 5,
        padding: compact ? '1px 7px' : '2px 9px',
        borderRadius: 999,
        fontSize: compact ? 10 : 11,
        lineHeight: compact ? '18px' : '20px',
        fontWeight: 600,
        whiteSpace: 'nowrap',
        color: meta.color,
        background: meta.background,
        border: `1px solid ${meta.border}`,
      }}
    >
      <span aria-hidden="true" style={{ width: 6, height: 6, borderRadius: '50%', background: meta.color }} />
      {meta.label}
    </span>
  );
}

export default ExecutionStatusBadge;
