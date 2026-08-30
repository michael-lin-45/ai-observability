import React from 'react';
import { getSpanPresentation } from '../utils/observabilityView';

/**
 * SpanList — v1.3 D2 两栏布局左栏：纵向 span 导航列表（Langfuse 式 span rail）。
 *
 * 将 span 树展平为行列表（DFS，保留嵌套深度缩进）：
 * - 每行 = 语义色点 + kind chip + 名称 + 耗时 + 状态点；
 * - 点击行选中 span（右栏 SpanInspector 展示详情）；
 * - 选中行高亮，未选中时右栏显示 Trace 概要。
 *
 * Props:
 * - nodes: SpanNodeVO[]（trace.spanTree）
 * - selectedSpanId: string | null
 * - onSelect: (span) => void
 */
function SpanList({ nodes = [], selectedSpanId = null, onSelect = () => {} }) {
  const rows = flatten(nodes);

  if (rows.length === 0) {
    return <div style={emptyStyle}>暂无 Span 数据</div>;
  }

  return (
    <div
      role="listbox"
      aria-label="Span 列表"
      data-testid="span-list"
      style={{ display: 'flex', flexDirection: 'column', gap: 2, overflowY: 'auto' }}
    >
      {rows.map(({ node, depth }) => (
        <SpanRow
          key={node.spanId || `${node.operationName}-${depth}`}
          node={node}
          depth={depth}
          selected={node.spanId === selectedSpanId}
          onSelect={onSelect}
        />
      ))}
    </div>
  );
}

function SpanRow({ node, depth, selected, onSelect }) {
  const presentation = getSpanPresentation(node);
  const status = String(node.statusCode || 'UNSET').toUpperCase();
  const isWarning = ['ERROR', 'ERR', 'FAILED'].includes(String(node.outcome || status).toUpperCase())
    || ['ERROR', 'ERR', 'FAILED'].includes(status);

  return (
    <div
      role="option"
      aria-selected={selected}
      tabIndex={0}
      onClick={() => onSelect(node)}
      onKeyDown={(e) => { if (e.key === 'Enter' || e.key === ' ') onSelect(node); }}
      style={{
        display: 'flex',
        alignItems: 'center',
        gap: 8,
        marginLeft: depth * 14,
        padding: '5px 8px',
        borderRadius: 6,
        cursor: 'pointer',
        background: selected ? '#e6f4ff' : 'transparent',
        borderLeft: `3px solid ${selected ? '#1677ff' : presentation.accent}`,
        fontSize: 12,
        whiteSpace: 'nowrap',
      }}
      onMouseEnter={(e) => { if (!selected) e.currentTarget.style.background = '#fafafa'; }}
      onMouseLeave={(e) => { if (!selected) e.currentTarget.style.background = 'transparent'; }}
    >
      <span style={{
        flexShrink: 0,
        fontSize: 9,
        fontWeight: 800,
        letterSpacing: '.04em',
        color: presentation.accent,
        minWidth: 56,
      }}>
        {presentation.label}
      </span>
      <span style={{
        flex: 1,
        minWidth: 0,
        overflow: 'hidden',
        textOverflow: 'ellipsis',
        color: selected ? '#0958d9' : 'rgba(0,0,0,.85)',
        fontWeight: selected ? 600 : 400,
      }} title={presentation.title}>
        {presentation.title}
      </span>
      <span style={{ flexShrink: 0, color: '#595959', fontVariantNumeric: 'tabular-nums', fontSize: 11 }}>
        {formatDuration(node.durationMs)}
      </span>
      <span
        aria-label={isWarning ? '异常' : '正常'}
        title={isWarning ? '异常' : '正常'}
        style={{
          flexShrink: 0,
          width: 7,
          height: 7,
          borderRadius: '50%',
          background: isWarning ? '#cf1322' : '#52c41a',
        }}
      />
    </div>
  );
}

/** DFS 展平 span 树（保留顺序与深度）。 */
function flatten(nodes, depth = 0, acc = []) {
  for (const node of nodes || []) {
    acc.push({ node, depth });
    if (node.children) flatten(node.children, depth + 1, acc);
  }
  return acc;
}

function formatDuration(value) {
  const duration = Number(value);
  if (!Number.isFinite(duration)) return '—';
  return duration >= 1000 ? `${(duration / 1000).toFixed(2)}s` : `${Math.round(duration)}ms`;
}

const emptyStyle = {
  padding: 24,
  textAlign: 'center',
  color: 'rgba(0,0,0,.45)',
  fontSize: 12,
  border: '1px dashed #d9d9d9',
  borderRadius: 8,
};

export default SpanList;
