import React from 'react';
import DataSourceStatusBadge from './DataSourceStatusBadge';

/** Compact, auditable provenance line shared by deterministic AI insight cards. */
function InsightEvidenceLine({ evidence, value, suffix = '' }) {
  if (!evidence || typeof evidence !== 'object') return null;
  const metricIds = Array.isArray(evidence.metricIds)
    ? evidence.metricIds
    : [evidence.metricId].filter(Boolean);

  return (
    <div
      style={{
        display: 'flex',
        alignItems: 'center',
        gap: 8,
        flexWrap: 'wrap',
        marginTop: 7,
        color: 'rgba(0,0,0,.45)',
        fontSize: 10,
      }}
    >
      <DataSourceStatusBadge
        status={evidence.sourceStatus}
        value={value}
        suffix={suffix}
        compact
        showValue={value !== null && value !== undefined}
      />
      {metricIds.map((metricId) => (
        <code key={metricId} style={{ color: '#595959', fontSize: 10 }}>{metricId}</code>
      ))}
      <span>
        {evidence.source || 'unknown'} · 样本 {evidence.sampleSize ?? 0}
      </span>
    </div>
  );
}

export default InsightEvidenceLine;
