import React from 'react';
import { itab } from '../../utils/nav';
import DataSourceStatusBadge from '../DataSourceStatusBadge';

/**
 * 诊断摘要 4 卡（V23 M6 / 任务分解 B3，对齐 DEMO V23）。
 *
 * 诊断摘要固定展示性能、交互深度、Token成本、用户反馈四个
 * 有生产者或可等待的模块；准确率与业务完成率等需要外部评测/下游状态的指标
 * 不在这里伪造数值。
 * 每张卡：维度名(11px 彩色) + 数值行(20px 800，单位 12px 同行不换行) + 副文(逐条一行，`· ` 起行)。
 * 点击下钻：性能/交互/Token → 智能诊断 TAB；满意度 → 满意度 TAB。
 *
 * 数据来自新增的 `risks` prop（后端就绪后由 insights 聚合取数；
 * 未就绪时由调用方注入 mock 形状，不要再从 RealtimeMetricsVO 取 KPI）。
 *
 * @typedef {Object} Risks
 * @property {number} perf        性能瓶颈计数
 * @property {number} depth      提问次数
 * @property {number} token      单轮均耗 Token
 * @property {number} satisfaction 有评价回答覆盖率
 * @property {Object} subs       { perf, depth, token, satisfaction } 各卡副文
 */

// mock 兜底形状（与 DEMO V23 L261-286 hex 完全一致）
export const DEFAULT_RISKS = {
  perf: '-',
  depth: '-',
  token: '-',
  satisfaction: '-',
  subs: {
    perf: '暂无真实数据',
    depth: 'USG-003 · 暂无真实数据',
    token: 'RUN-024 · 暂无真实数据',
    satisfaction: 'QLT-023 · 暂无真实数据',
  },
};

// 四卡静态样式（维度名色 / 背景 / 边框 / 下钻 TAB）
const CARD_CONFIG = [
  { key: 'perf', name: '性能瓶颈', color: '#ff4d4f', bg: '#fff7f7', border: '#ffccc7', tab: 'diagnosis' },
  { key: 'depth', name: '交互深度', color: '#faad14', bg: '#fffbe6', border: '#ffe58f', tab: 'diagnosis' },
  { key: 'token', name: 'Token成本', color: '#722ed1', bg: '#faf5ff', border: '#d3adf7', tab: 'diagnosis' },
  { key: 'satisfaction', name: '用户反馈', color: '#52c41a', bg: '#f6ffed', border: '#b7eb8f', tab: 'satisfaction' },
];

function DiagnosisSummary4Cards({ items, risks, sourceStatus = 'UNAVAILABLE' }) {
  const r = risks || DEFAULT_RISKS;
  const subs = r.subs || DEFAULT_RISKS.subs;

  const cards = Array.isArray(items) && items.length
    ? items
    : CARD_CONFIG.map((c) => ({
        ...c,
        value: r[c.key] != null
          ? r[c.key]
          : c.key === 'depth' ? (r.accuracy ?? r.fallback) : c.key === 'token' ? (r.conversion ?? r.guide) : '-',
        sub: subs[c.key] || '—',
        sourceStatus: typeof sourceStatus === 'string'
          ? sourceStatus
          : (sourceStatus?.[c.key] || 'UNAVAILABLE'),
      }));

  return (
    <div>
      <div style={sectionHeaderStyle('#1677ff')}>
        诊断摘要
        <span
          style={{ marginLeft: 'auto', fontSize: 11, color: '#1677ff', cursor: 'pointer' }}
          onClick={() => itab('diagnosis')}
        >
          查看智能诊断 →
        </span>
      </div>
      <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(min(100%, 210px), 1fr))', gap: 16 }}>
        {cards.map((c) => {
          // 副指标一行一项：多个副指标各自起行，旧单串 `sub` 仍兼容。
          const subLines = Array.isArray(c.subLines) ? c.subLines : (c.sub ? [c.sub] : []);
          return (
            <div
              key={c.key}
              onClick={() => itab(c.tab)}
              style={{
                background: c.bg,
                borderRadius: 8,
                boxShadow: '0 1px 2px rgba(0,0,0,.03)',
                padding: '16px 18px',
                cursor: 'pointer',
                borderLeft: `3px solid ${c.border}`,
                transition: 'box-shadow .2s',
              }}
              onMouseEnter={(e) => { e.currentTarget.style.boxShadow = '0 4px 12px rgba(0,0,0,.08)'; }}
              onMouseLeave={(e) => { e.currentTarget.style.boxShadow = '0 1px 2px rgba(0,0,0,.03)'; }}
            >
              <div style={{ display: 'flex', alignItems: 'center', gap: 6, marginBottom: 8 }}>
                <span style={{ fontSize: 11, color: c.color, fontWeight: 600 }}>{c.name}</span>
                <span style={{ marginLeft: 'auto' }}>
                  <DataSourceStatusBadge status={c.sourceStatus} compact showValue={false} />
                </span>
              </div>
              {/* 数值与单位同一行：字号收紧 + nowrap，避免长值换行挤成两行 */}
              <div style={{ display: 'flex', alignItems: 'baseline', gap: 3, whiteSpace: 'nowrap', marginTop: 2 }}>
                <span
                  style={{
                    fontFamily: '"JetBrains Mono", monospace',
                    fontWeight: 800,
                    fontSize: 20,
                    lineHeight: 1.2,
                    color: c.color,
                  }}
                >
                  {c.value}
                </span>
                {c.unit && (
                  <span style={{ fontSize: 12, fontWeight: 500, color: 'rgba(0,0,0,.45)' }}>{c.unit}</span>
                )}
              </div>
              {subLines.map((line, index) => (
                <div
                  key={line + index}
                  style={{ fontSize: 11, color: 'rgba(0,0,0,.45)', marginTop: index === 0 ? 6 : 2 }}
                >
                  {line}
                </div>
              ))}
            </div>
          );
        })}
      </div>
    </div>
  );
}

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

export default DiagnosisSummary4Cards;
