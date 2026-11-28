import React from 'react';
import DataSourceStatusBadge from './DataSourceStatusBadge';
import { useI18n } from '../i18n/I18nProvider';
import { phrase } from '../i18n/phrases';

/** Compact, auditable provenance line shared by deterministic AI insight cards. */
function InsightEvidenceLine({ evidence, value, suffix = '' }) {
  useI18n();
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
        {/* 0919 全景审核 PANO-9：缺字段说「样本 —」，`?? 0` 会把「没给样本数」说成「样本为 0」（I-43 同族） */}
        {evidence.source || 'unknown'}{phrase(' · 样本 ')}{evidence.sampleSize ?? '—'}
      </span>
    </div>
  );
}

export default InsightEvidenceLine;
