import React from 'react';
import { getSourceStatusMeta } from '../utils/observabilityView';

function DataSourceStatusBadge({ status, value, suffix = '', compact = false, showValue = true }) {
  const meta = getSourceStatusMeta(status);
  const hasValue = meta.numeric && value !== null && value !== undefined && Number.isFinite(Number(value));

  return (
    <span
      data-source-status={meta.status}
      style={{ display: 'inline-flex', alignItems: 'center', gap: compact ? 5 : 8, flexWrap: 'wrap' }}
    >
      {showValue && hasValue && (
        <strong style={{ fontVariantNumeric: 'tabular-nums', color: '#1f1f1f' }}>
          {value}{suffix}
        </strong>
      )}
      {showValue && !hasValue && <strong aria-label="无可用数值">—</strong>}
      <span
        style={{
          display: 'inline-flex',
          alignItems: 'center',
          padding: compact ? '1px 6px' : '2px 8px',
          borderRadius: 999,
          fontSize: compact ? 10 : 11,
          fontWeight: 600,
          color: meta.color,
          background: meta.background,
          border: `1px solid ${meta.border}`,
        }}
      >
        {meta.label}
      </span>
      <code style={{ fontSize: 9, color: '#8c8c8c' }}>{meta.status}</code>
    </span>
  );
}

export default DataSourceStatusBadge;
