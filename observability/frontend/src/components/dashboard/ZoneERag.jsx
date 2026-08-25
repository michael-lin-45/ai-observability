import React from 'react';
import MetricCard from '../MetricCard';
import ZoneBadge from './ZoneBadge';

const RAG_COLOR = '#08979c';

function ZoneERag({ metrics }) {
  if (!metrics) return null;

  const cards = [
    ['检索时延 P95', '🔍', 'ragRetrievalP95', 'ms', '召回与重排端到端时延'],
    ['命中率（Top-K）', '🎯', 'ragHitRateTopK', '%', 'Top-K 命中阈值占比'],
    ['Top-K 相关性', '📐', 'ragTopKRelevance', '分', '平均相关性评分（0~1）'],
  ].map(([label, icon, key, unit, sub]) => {
    const value = metrics[key];
    return {
      label,
      icon,
      value: value ?? '-',
      unit,
      sub: value == null ? `${sub}；当前 Core RAG 链路未接入` : sub,
      sourceStatus: value == null ? 'NOT_IMPLEMENTED' : 'FRESH',
      empty: value == null,
      emptyText: '待实现',
    };
  });

  return (
    <div>
      <div style={sectionHeaderStyle(RAG_COLOR)}>
        <ZoneBadge letter="E" color={RAG_COLOR} />
        知识检索（RAG）
        <span style={pendingStyle}>一期接口预留</span>
      </div>
      <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(min(100%, 260px), 1fr))', gap: 16 }}>
        {cards.map((card) => <MetricCard key={card.label} {...card} />)}
      </div>
    </div>
  );
}

const pendingStyle = {
  marginLeft: 'auto',
  fontSize: 11,
  color: '#d48806',
  background: '#fffbe6',
  border: '1px solid #ffe7ba',
  borderRadius: 4,
  padding: '1px 8px',
};

function sectionHeaderStyle(color) {
  return {
    fontSize: 13,
    fontWeight: 600,
    color: 'rgba(0,0,0,.65)',
    marginBottom: 12,
    display: 'flex',
    alignItems: 'center',
    gap: 8,
    paddingLeft: 10,
    borderLeft: `3px solid ${color}`,
  };
}

export default ZoneERag;
