import React, { useEffect, useState } from 'react';
import IOCards from './IOCards';
import SpanTree from './SpanTree';
import WaterfallChart from './charts/WaterfallChart';
import GraphExecutionView from './GraphExecutionView';
import ExecutionStatusBadge from './ExecutionStatusBadge';
import { maskSensitiveText } from '../utils/observabilityView';

/**
 * TraceDetailModal — 全屏 Trace 详情 Modal（v1.2 三视图）
 *
 * 结构（参照 v1.2 Trace 链路可视化统一方案 §4.1，业界共识：多视图并存）：
 * - 请求概要：输入/输出双色卡片（IOCards）
 * - Tab 1「Span 树」（默认，用户视角）：语义树 + span 级 IO 受控投影
 * - Tab 2「瀑布图」（技术视角）：语义色条 + TTFT + E2E 总耗时
 * - Tab 3「Graph 视图」（执行结构视角）：Graph Run 分段 → 实际执行 Node 链
 *
 * Props:
 * - trace: trace 详情对象
 * - visible: boolean
 * - onClose: () => void
 */
const TRACE_VIEWS = [
  { key: 'tree', label: 'Span 树' },
  { key: 'waterfall', label: '瀑布图' },
  { key: 'graph', label: 'Graph 视图' },
];

function TraceDetailModal({ trace, visible, onClose }) {
  const [view, setView] = useState('tree');

  // ESC 关闭弹窗（兼容遮罩/✕ 之外的键盘关闭）
  useEffect(() => {
    if (!visible) return;
    const onKey = (e) => { if (e.key === 'Escape') onClose(); };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [visible, onClose]);

  // 切换 trace 时回到默认视图
  useEffect(() => {
    if (visible) setView('tree');
  }, [visible, trace?.traceId]);

  if (!visible || !trace) return null;

  // IOCards: try multiple field name conventions from backend
  // Prefer ioInput/ioOutput objects, fallback to input/output, then inputText/outputText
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

  // Build waterfall spans from real data only
  const waterfallSpans = buildWaterfallSpans(trace);
  const hasGraphSpans = containsGraphRun(trace.spanTree);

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
          width: '90%',
          maxWidth: 960,
          maxHeight: '85vh',
          display: 'flex',
          flexDirection: 'column',
          overflow: 'hidden',
          boxShadow: '0 6px 16px rgba(0,0,0,.08), 0 3px 6px rgba(0,0,0,.12)',
        }}
      >
        {/* Modal 头部 */}
        <div
          style={{
            padding: '16px 24px',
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

        {/* Modal 主体 */}
        <div style={{ flex: 1, overflowY: 'auto', padding: '20px 24px' }}>
          {/* (1) 输入/输出双色卡片 */}
          <div
            style={{
              background: '#fff',
              borderRadius: 8,
              boxShadow: '0 1px 2px rgba(0,0,0,.03)',
              padding: 20,
              marginBottom: 16,
            }}
          >
            <div style={{
              fontSize: 13,
              fontWeight: 600,
              marginBottom: 12,
              display: 'flex',
              alignItems: 'center',
              justifyContent: 'space-between',
            }}>
              <span>请求概要</span>
              <span style={{ fontSize: 11, color: 'rgba(0,0,0,.45)' }}>
                {trace.agentChain ? `业务链：${trace.agentChain}` : '业务链：—'}
              </span>
            </div>
            <IOCards input={input} output={output} />
          </div>

          {/* (2) 三视图 Tab：Span 树 / 瀑布图 / Graph 视图 */}
          <div
            style={{
              background: '#fff',
              borderRadius: 8,
              boxShadow: '0 1px 2px rgba(0,0,0,.03)',
              padding: 20,
              marginBottom: 16,
            }}
          >
            <div
              role="tablist"
              aria-label="Trace 视图切换"
              style={{ display: 'flex', gap: 4, borderBottom: '1px solid #f0f0f0', marginBottom: 14 }}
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
              <span style={{ marginLeft: 'auto', fontSize: 11, color: 'rgba(0,0,0,.45)', alignSelf: 'center' }}>
                {view === 'tree' && '仅展示实际执行 Span · 点击节点「输入/输出」查看受控投影'}
                {view === 'waterfall' && '语义色条 · TTFT 黄色虚线'}
                {view === 'graph' && (hasGraphSpans ? '按 Graph Run 分段 · 只显示实际执行 Node' : '该 Trace 无 Graph Run')}
              </span>
            </div>

            {/* Tab 1: Span 树（默认） */}
            {view === 'tree' && (
              <div style={{ padding: '12px 0' }} data-testid="trace-view-tree">
                {trace.spanTree && trace.spanTree.length > 0 ? (
                  <SpanTree
                    nodes={trace.spanTree}
                    reRouted={trace.reRouted}
                    reRoutePath={trace.reRoutePath}
                  />
                ) : (
                  <div style={{
                    textAlign: 'center',
                    padding: '40px 0',
                    color: 'rgba(0,0,0,.25)',
                    fontSize: 13,
                  }}>
                    暂无 Span 数据
                  </div>
                )}
              </div>
            )}

            {/* Tab 2: 瀑布图 */}
            {view === 'waterfall' && (
              <div data-testid="trace-view-waterfall">
                {(trace.ttft ?? trace.ttftMs) != null && (
                  <span style={{
                    display: 'inline-flex',
                    alignItems: 'center',
                    gap: 4,
                    padding: '2px 8px',
                    borderRadius: 4,
                    fontSize: 10,
                    fontWeight: 500,
                    background: '#fffbe6',
                    color: '#faad14',
                    border: '1px solid #ffe58f',
                    marginBottom: 8,
                  }}>
                    TTFT {trace.ttft ?? trace.ttftMs}ms
                  </span>
                )}
                <WaterfallChart
                  spans={waterfallSpans}
                  ttftMs={trace.ttft ?? trace.ttftMs}
                  totalMs={trace.durationMs || trace.totalDurationMs}
                />
              </div>
            )}

            {/* Tab 3: Graph 视图 */}
            {view === 'graph' && (
              <div style={{ padding: '4px 0' }} data-testid="trace-view-graph">
                <GraphExecutionView nodes={trace.spanTree || []} />
              </div>
            )}
          </div>
        </div>
      </div>
    </div>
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
  // No real waterfall data — return empty; WaterfallChart should handle empty state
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

export default TraceDetailModal;
