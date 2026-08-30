import React, { useEffect, useState } from 'react';
import IOCards from './IOCards';
import SpanList from './SpanList';
import SpanInspector from './SpanInspector';
import WaterfallChart from './charts/WaterfallChart';
import GraphExecutionView from './GraphExecutionView';
import ExecutionStatusBadge from './ExecutionStatusBadge';
import { maskSensitiveText } from '../utils/observabilityView';

/**
 * TraceDetailModal — 全屏 Trace 详情 Modal（v1.3 两栏 Inspector 重设计）
 *
 * 结构（参照 v1.3 §D2，Langfuse/LangSmith 式两栏布局）：
 * - 左栏（42%）：纵向 span 导航——「Span 树」（默认）或「时间线」（瀑布图）；
 * - 右栏（58%）Inspector：
 *   - 未选中 span：Trace 概要（请求输入/输出 IOCards + 元信息）；
 *   - 选中 span：Span Inspector（指标 + 原始输入/输出 + 属性表）；
 * - 「Graph 视图」Tab 全宽：Graph Run 分段 → 纵向 Node 链（v1.3 D3）。
 *
 * Props:
 * - trace: trace 详情对象
 * - visible: boolean
 * - onClose: () => void
 */
const TRACE_VIEWS = [
  { key: 'tree', label: 'Span 树' },
  { key: 'timeline', label: '时间线' },
  { key: 'graph', label: 'Graph 视图' },
];

function TraceDetailModal({ trace, visible, onClose }) {
  const [view, setView] = useState('tree');
  const [selectedSpanId, setSelectedSpanId] = useState(null);

  // ESC 关闭弹窗（兼容遮罩/✕ 之外的键盘关闭）
  useEffect(() => {
    if (!visible) return;
    const onKey = (e) => { if (e.key === 'Escape') onClose(); };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [visible, onClose]);

  // 切换 trace 时回到默认视图并清空选中
  useEffect(() => {
    if (visible) {
      setView('tree');
      setSelectedSpanId(null);
    }
  }, [visible, trace?.traceId]);

  if (!visible || !trace) return null;

  // IOCards: try multiple field name conventions from backend
  const rawInput = trace.ioInput || trace.input || { content: trace.inputText || '' };
  const rawOutput = trace.ioOutput || trace.output || { content: trace.outputText || '' };
  const input = {
    label: rawInput.label || '用户原始请求',
    content: maskSensitiveText(rawInput.content || '-'),
  };
  const output = {
    label: rawOutput.label || '最终输出',
    content: maskSensitiveText(rawOutput.content || '-'),
  };

  const waterfallSpans = buildWaterfallSpans(trace);
  const hasGraphSpans = containsGraphRun(trace.spanTree);
  const selectedSpan = selectedSpanId ? findSpanById(trace.spanTree, selectedSpanId) : null;
  const isTwoColumn = view === 'tree' || view === 'timeline';

  return (
    <div
      role="dialog"
      aria-label="Trace 详情"
      style={{
        position: 'fixed',
        top: 0,
        left: 0,
        right: 0,
        bottom: 0,
        background: 'rgba(0,0,0,.45)',
        zIndex: 1000,
        display: 'flex',
        alignItems: 'center',
        justifyContent: 'center',
      }}
      onClick={(e) => { if (e.target === e.currentTarget) onClose(); }}
    >
      <div
        style={{
          background: '#fff',
          borderRadius: 8,
          width: '92%',
          maxWidth: 1200,
          maxHeight: '86vh',
          display: 'flex',
          flexDirection: 'column',
          overflow: 'hidden',
          boxShadow: '0 6px 16px rgba(0,0,0,.08), 0 3px 6px rgba(0,0,0,.12)',
        }}
      >
        {/* Modal 头部 */}
        <div
          style={{
            padding: '14px 24px',
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'space-between',
            borderBottom: '1px solid #f0f0f0',
          }}
        >
          <div style={{ display: 'flex', alignItems: 'center', gap: 12 }}>
            <span style={{ fontSize: 16, fontWeight: 600 }}>🔗 Trace 详情</span>
            {trace.traceId && (
              <span style={{
                fontFamily: '"JetBrains Mono", monospace',
                fontSize: 12,
                color: '#1677ff',
                background: '#e6f4ff',
                padding: '2px 8px',
                borderRadius: 4,
              }} title={trace.traceId}>
                {trace.traceId}
              </span>
            )}
            {(trace.status || trace.statusCode) && (
              <ExecutionStatusBadge status={trace.status || trace.statusCode} />
            )}
          </div>
          <span
            onClick={onClose}
            style={{
              cursor: 'pointer',
              fontSize: 18,
              color: 'rgba(0,0,0,.65)',
              padding: '4px 8px',
              borderRadius: 4,
            }}
            onMouseEnter={(e) => { e.currentTarget.style.background = '#f5f5f5'; }}
            onMouseLeave={(e) => { e.currentTarget.style.background = 'transparent'; }}
          >
            ✕
          </span>
        </div>

        {/* 视图切换 Tab */}
        <div
          role="tablist"
          aria-label="Trace 视图切换"
          style={{
            display: 'flex',
            gap: 4,
            borderBottom: '1px solid #f0f0f0',
            padding: '0 24px',
          }}
        >
          {TRACE_VIEWS.map((v) => (
            <button
              key={v.key}
              type="button"
              role="tab"
              aria-selected={view === v.key}
              onClick={() => setView(v.key)}
              style={view === v.key ? activeTabStyle : tabStyle}
            >
              {v.label}
            </button>
          ))}
          <span style={{ marginLeft: 'auto', fontSize: 11, color: 'rgba(0,0,0,.45)', alignSelf: 'center', paddingRight: 8 }}>
            {view === 'tree' && '点击左侧行，右侧查看 span 原始输入/输出'}
            {view === 'timeline' && '行 = span · 语义色条 · depth 缩进 · TTFT 黄虚线'}
            {view === 'graph' && (hasGraphSpans ? '按 Graph Run 分段 · 纵向 Node 链' : '该 Trace 无 Graph Run')}
          </span>
        </div>

        {/* Modal 主体 */}
        <div style={{ flex: 1, minHeight: 0, overflowY: 'auto', padding: '16px 24px' }}>
          {isTwoColumn ? (
            <div style={{ display: 'flex', gap: 16, minHeight: 0, height: '100%' }}>
              {/* 左栏：span 导航（Span 树 / 时间线瀑布） */}
              <div
                style={{
                  flexBasis: '42%',
                  flexShrink: 0,
                  border: '1px solid #f0f0f0',
                  borderRadius: 8,
                  padding: 10,
                  overflowY: 'auto',
                  minHeight: 0,
                }}
                data-testid="trace-view-left"
              >
                {view === 'tree' ? (
                  <div data-testid="trace-view-tree">
                    <SpanList
                      nodes={trace.spanTree || []}
                      selectedSpanId={selectedSpanId}
                      onSelect={(span) => setSelectedSpanId(span?.spanId || null)}
                    />
                  </div>
                ) : (
                  <div data-testid="trace-view-timeline">
                    <WaterfallChart
                      spans={waterfallSpans}
                      ttftMs={trace.ttft ?? trace.ttftMs}
                      totalMs={trace.durationMs || trace.totalDurationMs}
                      onSelect={(span) => setSelectedSpanId(span?.spanId || null)}
                    />
                  </div>
                )}
              </div>

              {/* 右栏：Inspector（未选中 → Trace 概要；选中 → Span Inspector） */}
              <div
                style={{
                  flex: 1,
                  minWidth: 0,
                  border: '1px solid #f0f0f0',
                  borderRadius: 8,
                  padding: '14px 16px',
                  overflowY: 'auto',
                  minHeight: 0,
                }}
                data-testid="trace-view-inspector"
              >
                {selectedSpan ? (
                  <SpanInspector span={selectedSpan} />
                ) : (
                  <TraceSummary trace={trace} input={input} output={output} />
                )}
              </div>
            </div>
          ) : (
            /* Graph 视图全宽 */
            <div style={{ padding: '4px 0' }} data-testid="trace-view-graph">
              <GraphExecutionView nodes={trace.spanTree || []} />
            </div>
          )}
        </div>
      </div>
    </div>
  );
}

/** 未选中 span 时的 Trace 概要：IO 卡片 + 元信息。 */
function TraceSummary({ trace, input, output }) {
  const ttft = trace.ttft ?? trace.ttftMs;
  const duration = trace.durationMs || trace.totalDurationMs;
  const tokens = trace.tokens || trace.totalTokens;

  return (
    <div data-testid="trace-summary">
      <div style={{
        fontSize: 13,
        fontWeight: 600,
        marginBottom: 12,
        display: 'flex',
        alignItems: 'center',
        justifyContent: 'space-between',
      }}>
        <span>Trace 概要</span>
        <span style={{ fontSize: 11, color: 'rgba(0,0,0,.45)' }}>
          {trace.agentChain ? `业务链：${trace.agentChain}` : '业务链：—'}
        </span>
      </div>
      <IOCards input={input} output={output} />
      <div style={{ display: 'flex', flexWrap: 'wrap', gap: 8, marginTop: 4 }}>
        <SummaryPill label="总耗时" value={duration != null ? formatDuration(duration) : '—'} />
        <SummaryPill label="TTFT" value={ttft != null ? `${ttft}ms` : '—'} />
        {tokens != null && <SummaryPill label="Tokens" value={String(tokens)} />}
        {trace.intent && <SummaryPill label="意图" value={trace.intent} />}
      </div>
    </div>
  );
}

function SummaryPill({ label, value }) {
  return (
    <span style={{
      display: 'inline-flex',
      alignItems: 'center',
      gap: 6,
      padding: '3px 10px',
      borderRadius: 12,
      background: '#fafafa',
      border: '1px solid #f0f0f0',
      fontSize: 11,
    }}>
      <span style={{ color: '#8c8c8c' }}>{label}</span>
      <span style={{ color: '#1f1f1f', fontWeight: 600 }}>{value}</span>
    </span>
  );
}

const tabStyle = {
  border: 'none',
  background: 'transparent',
  padding: '8px 14px',
  fontSize: 13,
  color: 'rgba(0,0,0,.65)',
  cursor: 'pointer',
  borderBottom: '2px solid transparent',
};

const activeTabStyle = {
  ...tabStyle,
  color: '#1677ff',
  fontWeight: 600,
  borderBottom: '2px solid #1677ff',
};

/**
 * Build waterfall spans from trace data.
 * Only uses real data; returns empty array when no waterfall data is available.
 */
function buildWaterfallSpans(trace) {
  if (trace.waterfallSpans && trace.waterfallSpans.length > 0) {
    return trace.waterfallSpans;
  }
  return [];
}

/** 判断 span 树是否含 GRAPH_RUN（用于 Graph 视图 Tab 提示文案）。 */
function containsGraphRun(nodes) {
  for (const node of nodes || []) {
    if (String(node.spanKind || '').toUpperCase() === 'GRAPH_RUN') return true;
    if (node.children && containsGraphRun(node.children)) return true;
  }
  return false;
}

/** 在 span 树中按 spanId 查找节点。 */
function findSpanById(nodes, spanId) {
  for (const node of nodes || []) {
    if (node.spanId === spanId) return node;
    const found = node.children ? findSpanById(node.children, spanId) : null;
    if (found) return found;
  }
  return null;
}

function formatDuration(value) {
  const duration = Number(value);
  if (!Number.isFinite(duration)) return '—';
  return duration >= 1000 ? `${(duration / 1000).toFixed(2)}s` : `${Math.round(duration)}ms`;
}

export default TraceDetailModal;
