import React from 'react';
import { itab } from '../../utils/nav';
import MetricCard from '../MetricCard';
import ZoneBadge from './ZoneBadge';

const ZONE_COLOR = '#52c41a';

/** Semantic quality distinguishes externally judged truth from internal proxy telemetry. */
function ZoneCSemantic({ metrics }) {
  if (!metrics) return null;

  const rerouteWarn = metrics.rerouteRate != null && metrics.rerouteRate > 20;
  const cards = [
    {
      label: '意图识别准确率（外部评测）',
      icon: '🎯',
      value: '-',
      unit: '',
      sourceStatus: 'WAITING_SOURCE',
      metricId: 'QLT-025',
      empty: true,
      emptyText: '待外部评测',
      sub: '需接入裁判 LLM 或人工标注系统；内部路由结果不替代评测真值',
    },
    {
      label: '改写规则一致率（内部代理）',
      icon: '🧭',
      value: metrics.rewriteAccuracy != null ? metrics.rewriteAccuracy : '-',
      unit: '%',
      sourceStatus: metricStatus(metrics, 'rewriteAccuracy', metrics.rewriteAccuracy),
      empty: metrics.rewriteAccuracy == null,
      emptyText: '暂无样本',
      sub: '基于可客观采集的 rule_check；不等同于外部语义正确率',
    },
    {
      label: '重路由比率（Reroute）',
      icon: '↪',
      value: metrics.rerouteRate != null ? metrics.rerouteRate : '-',
      unit: '%',
      sourceStatus: metricStatus(metrics, 'rerouteRate', metrics.rerouteRate),
      empty: metrics.rerouteRate == null,
      emptyText: '暂无样本',
      sub: rerouteWarn ? '超过 20% 观察阈值，请下钻核对 Graph Node 路径' : '低置信度触发再次路由的客观比率',
    },
  ];

  return (
    <div>
      <div style={sectionHeaderStyle(ZONE_COLOR)}>
        <ZoneBadge letter="C" color={ZONE_COLOR} />
        语义质量
        <span style={mixedSourceStyle}>内部代理 + 外部评测</span>
      </div>
      <div
        onClick={() => itab('diagnosis')}
        style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(min(100%, 260px), 1fr))', gap: 16 }}
      >
        {cards.map((card) => <MetricCard key={card.label} {...card} />)}
      </div>
    </div>
  );
}

function metricStatus(metrics, metricKey, value) {
  if (value == null) return 'UNAVAILABLE';
  const fallbackMetrics = Array.isArray(metrics.fallbackMetrics) ? metrics.fallbackMetrics : [];
  return fallbackMetrics.includes(metricKey) ? 'STALE' : 'FRESH';
}

const mixedSourceStyle = {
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

export default ZoneCSemantic;
