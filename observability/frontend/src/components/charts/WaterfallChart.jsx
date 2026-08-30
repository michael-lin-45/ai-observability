import React from 'react';
import { getSpanKindMeta } from '../../utils/observabilityView';

/**
 * WaterfallChart — Span 瀑布图（v1.3 D4 通用化）
 *
 * 业界模式（Jaeger/Tempo/Langfuse timeline）：
 * - 行 = span（operation name 派生标签 + 语义 kind chip），嵌套用 depth 缩进；
 * - 语义色板着色（与 Span 树/列表同色），无 L0/L1/L2 定制文案；
 * - TTFT 黄色虚线 + E2E 总耗时条；
 * - 点击行选中 span（两栏布局左栏 → 右栏 Inspector）。
 *
 * Props:
 * - spans: { label, spanKind, depth, startOffsetMs, durationMs, spanId }[]
 * - ttftMs: TTFT 时间点
 * - totalMs: 总耗时
 * - onSelect: (span) => void
 */
const LABEL_WIDTH = 150;
const CONTAINER_PADDING = 16;

function WaterfallChart({ spans = [], ttftMs, totalMs, onSelect = null }) {
  if (!spans || spans.length === 0) {
    return (
      <div style={{ padding: 16, textAlign: 'center', color: 'rgba(0,0,0,.45)', fontSize: 12 }}>
        暂无 Span 数据
      </div>
    );
  }

  // v1.3：行自带 depth（树 DFS 顺序）时不重排，保证父先于子；
  // 旧版数据无 depth 时按开始时间排序兜底。
  const hasDepth = spans.some((s) => typeof s.depth === 'number');
  const sortedSpans = hasDepth
    ? [...spans]
    : [...spans].sort((a, b) => (a.startOffsetMs ?? a.startMs ?? 0) - (b.startOffsetMs ?? b.startMs ?? 0));

  const maxMs = totalMs || Math.max(...sortedSpans.map(s => (s.startOffsetMs ?? s.startMs ?? 0) + (s.durationMs || 0)));

  const layerColors = {
    'L0': '#1677ff',
    'L1-LLM1': '#722ed1',
    'L1-LLM2': '#722ed1',
    'L1': '#722ed1',
    'L2': '#52c41a',
    'HTTP': '#8c8c8c',
  };

  // TTFT 以「条形区」（右移 LABEL_WIDTH + padding）为坐标基准，与 span 条 left 算法一致。
  const ttftFraction = ttftMs != null && maxMs > 0 ? ttftMs / maxMs : null;
  const barAreaOffset = CONTAINER_PADDING + LABEL_WIDTH;
  const barAreaWidth = `100% - ${barAreaOffset + CONTAINER_PADDING}px`;

  return (
    <div
      style={{
        background: '#fafafa',
        borderRadius: 6,
        padding: CONTAINER_PADDING,
        position: 'relative',
      }}
    >
      {/* TTFT 黄色虚线：定位到「首 Token」时间点在时间轴上的像素位置。 */}
      {ttftFraction != null && (
        <div
          style={{
            position: 'absolute',
            top: 8,
            bottom: 8,
            left: `calc(${barAreaOffset}px + (${barAreaWidth}) * ${ttftFraction})`,
            borderLeft: '2px dashed #faad14',
            zIndex: 2,
            pointerEvents: 'none',
          }}
        >
          <span
            style={{
              position: 'absolute',
              top: -2,
              left: 5,
              color: '#faad14',
              fontWeight: 700,
              fontSize: 11,
              fontFamily: '"JetBrains Mono", monospace',
              background: '#fafafa',
              padding: '2px 5px',
              borderRadius: 3,
              whiteSpace: 'nowrap',
            }}
          >
            TTFT {ttftMs}ms
          </span>
        </div>
      )}

      {/* E2E 总耗时条（占满整条时间轴） */}
      <div style={{ display: 'flex', alignItems: 'center', height: 30, marginBottom: 4 }}>
        <span style={labelColumnStyle}>
          E2E 总耗时
        </span>
        <div style={{ flex: 1, position: 'relative', height: 18 }}>
          <div
            style={{
              position: 'absolute',
              left: '0%',
              height: 18,
              borderRadius: 3,
              background: '#262626',
              width: '100%',
              display: 'inline-flex',
              alignItems: 'center',
              padding: '0 6px',
              fontSize: 10,
              color: '#fff',
              whiteSpace: 'nowrap',
            }}
          >
            {Math.round(maxMs)}ms
          </div>
        </div>
      </div>

      {sortedSpans.map((span, idx) => {
        const startPct = ((span.startOffsetMs ?? span.startMs ?? 0) / maxMs) * 100;
        const widthPct = ((span.durationMs || 0) / maxMs) * 100;
        const kind = span.spanKind || 'OTHER';
        const kindMeta = getSpanKindMeta(kind);
        // v1.2 §4.4：语义色板优先；后端 color / 旧版 layer 色仅兜底
        const color = kindMeta.color || span.color || layerColors[span.layer] || '#1677ff';
        const depth = typeof span.depth === 'number' ? span.depth : 0;

        return (
          <div
            key={span.spanId || idx}
            onClick={onSelect ? () => onSelect(span) : undefined}
            style={{
              display: 'flex',
              alignItems: 'center',
              height: 30,
              marginBottom: 2,
              cursor: onSelect ? 'pointer' : 'default',
              borderRadius: 4,
            }}
            data-testid="waterfall-row"
          >
            {/* 标签列：kind chip + 名称，depth 缩进 */}
            <span
              style={{
                ...labelColumnStyle,
                paddingLeft: depth * 10,
                display: 'flex',
                alignItems: 'center',
                gap: 5,
              }}
            >
              <span
                title={kindMeta.label}
                style={{
                  flexShrink: 0,
                  width: 8,
                  height: 8,
                  borderRadius: 2,
                  background: color,
                }}
              />
              <span
                style={{
                  overflow: 'hidden',
                  textOverflow: 'ellipsis',
                  whiteSpace: 'nowrap',
                }}
                title={span.label || span.operationName || '-'}
              >
                {span.label || span.operationName || '-'}
              </span>
            </span>

            {/* 条形 */}
            <div style={{ flex: 1, position: 'relative', height: 18 }}>
              <div
                style={{
                  position: 'absolute',
                  left: `${startPct}%`,
                  display: 'inline-flex',
                  alignItems: 'center',
                  height: 18,
                  borderRadius: 3,
                  padding: '0 6px',
                  fontSize: 10,
                  color: '#fff',
                  whiteSpace: 'nowrap',
                  background: color,
                  width: `${Math.max(widthPct, 2)}%`,
                  minWidth: 30,
                }}
              >
                {span.durationMs}ms
              </div>
            </div>
          </div>
        );
      })}
    </div>
  );
}

const labelColumnStyle = {
  width: LABEL_WIDTH,
  fontSize: 12,
  color: 'rgba(0,0,0,.65)',
  paddingRight: 12,
  flexShrink: 0,
  boxSizing: 'border-box',
  textAlign: 'left',
};

export default WaterfallChart;
