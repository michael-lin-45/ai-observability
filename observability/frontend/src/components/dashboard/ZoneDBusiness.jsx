import React, { useCallback, useState } from 'react';
import { itab } from '../../utils/nav';
import MetricCard from '../MetricCard';
import ZoneBadge from './ZoneBadge';
import { getCardClickCount, getHumanClickCount } from '../../services/businessEvents';
import usePolling from '../../hooks/usePolling';

const ZONE_COLOR = '#d48806';

function ZoneDBusiness({ metrics }) {
  const [cardClick, setCardClick] = useState(null);
  const [humanClick, setHumanClick] = useState(null);
  const [eventSourceStatus, setEventSourceStatus] = useState('WAITING_SOURCE');

  const loadCounts = useCallback(async () => {
    try {
      const [cardResult, humanResult] = await Promise.all([
        getCardClickCount(null, null),
        getHumanClickCount(null, null),
      ]);
      const nextCardCount = asCount(cardResult);
      const nextHumanCount = asCount(humanResult);
      setCardClick(nextCardCount);
      setHumanClick(nextHumanCount);
      setEventSourceStatus(nextCardCount == null || nextHumanCount == null ? 'UNAVAILABLE' : 'FRESH');
    } catch (err) {
      setEventSourceStatus('UNAVAILABLE');
    }
  }, []);

  usePolling(loadCounts, 10000, true);

  const completionRate = metrics?.completionRate ?? null;
  const completionStatus = completionRate == null
    ? 'WAITING_SOURCE'
    : (metrics?.fallbackMetrics || []).includes('businessCompletion') ? 'STALE' : 'FRESH';
  const cards = [
    {
      label: '业务完成率',
      icon: '✅',
      value: completionRate ?? '-',
      unit: '%',
      sourceStatus: completionStatus,
      empty: completionRate == null,
      emptyText: '等待业务结果',
      sub: '成功业务结果 / 已形成明确结果的会话',
    },
    {
      label: '业务引导办理次数',
      icon: '🧾',
      value: cardClick ?? '-',
      unit: '次',
      sourceStatus: eventSourceStatus,
      empty: cardClick == null,
      emptyText: '等待埋点',
      sub: 'mbank_card_click 业务事件（Kafka/Outbox 权威留底）',
    },
    {
      label: '转人工次数',
      icon: '👤',
      value: humanClick ?? '-',
      unit: '次',
      sourceStatus: eventSourceStatus,
      empty: humanClick == null,
      emptyText: '等待埋点',
      sub: 'mbank_human_click 业务事件（Kafka/Outbox 权威留底）',
    },
  ];

  return (
    <div>
      <div style={sectionHeaderStyle(ZONE_COLOR)}>
        <ZoneBadge letter="D" color={ZONE_COLOR} />
        业务效果
        <span style={mixedSourceStyle}>业务结果 + 业务事件</span>
      </div>
      <div
        onClick={() => itab('funnel')}
        style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(min(100%, 260px), 1fr))', gap: 16 }}
      >
        {cards.map((card) => <MetricCard key={card.label} {...card} />)}
      </div>
    </div>
  );
}

function asCount(value) {
  if (typeof value === 'number' && Number.isFinite(value)) return Math.round(value);
  if (value && value.count != null && Number.isFinite(Number(value.count))) return Math.round(Number(value.count));
  return null;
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

export default ZoneDBusiness;
