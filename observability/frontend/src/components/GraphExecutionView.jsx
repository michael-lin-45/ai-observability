import { useI18n } from "../i18n/I18nProvider";
import { phrase } from "../i18n/phrases";
import React from 'react';
import ExecutionStatusBadge from './ExecutionStatusBadge';
import { getSpanKindMeta } from '../utils/observabilityView';

/**
 * GraphExecutionView — Graph 执行视图（v1.3 D3 纵向 Node 链）
 *
 * 按 graph.run.id 分段；每段为「实际执行 Node 纵向卡片链」（↓ 连接，纵向可见更多内容）：
 * - 段头：Graph ID + run ID + outcome + 耗时
 * - 中断 Run 段尾显示「业务中断 · 等待用户补充」标记（业务状态色，非系统错误）
 * - 只显示实际执行 Node，不合成计划节点；原子调用 span 在 Span 树/时间线查看
 *
 * Props:
 * - nodes: SpanNodeVO[]（trace.spanTree，根数组）
 */
function GraphExecutionView({ nodes = [] }) {
  useI18n();
  const runs = collectRuns(nodes);

  if (runs.length === 0) {
    return (
      <div style={emptyStyle}>{phrase("暂无 Graph Run 数据（该 Trace 不含 agent.graph.* span，请在 Span 树查看）")}</div>
    );
  }

  return (
    <div aria-label={phrase("Graph 执行视图")} style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
      {runs.map((run) => (
        <RunSegment key={run.runId || run.index} run={run} />
      ))}
    </div>
  );
}

/** 从 span 树收集 GRAPH_RUN span（含其子树中的 node 链）。 */
function collectRuns(nodes, runs = [], depth = 0) {
  for (const node of nodes || []) {
    const kind = String(node.spanKind || '').toUpperCase();
    if (kind === 'GRAPH_RUN') {
      runs.push({
        runId: node.graphRunId,
        graphId: node.graphId || deriveGraphId(node.operationName),
        outcome: node.outcome,
        durationMs: node.durationMs,
        ioPrompt: node.ioPrompt,
        ioResponse: node.ioResponse,
        nodes: flattenGraphNodes(node.children || []),
      });
    }
    // 深层嵌套的 run（如 reroute 后新一轮）也收集
    if (depth < 8 && node.children) {
      collectRuns(node.children, runs, depth + 1);
    }
  }
  runs.forEach((r, i) => { r.index = i; });
  return runs;
}

/** 收集 run 子树中的 GRAPH_NODE（按出现顺序）。 */
function flattenGraphNodes(nodes, acc = []) {
  for (const node of nodes || []) {
    const kind = String(node.spanKind || '').toUpperCase();
    if (kind === 'GRAPH_NODE') {
      acc.push({
        nodeId: node.nodeId || node.operationName,
        outcome: node.outcome,
        durationMs: node.durationMs,
        atomic: countAtomicChildren(node),
      });
    }
    if (node.children) flattenGraphNodes(node.children, acc);
  }
  return acc;
}

function countAtomicChildren(node) {
  return (node.children || []).filter((c) => {
    const k = String(c.spanKind || '').toUpperCase();
    return ['GEN_AI', 'TOOL', 'RAG', 'MCP', 'SKILL', 'AGENT', 'DB', 'HTTP'].includes(k);
  }).length;
}

function deriveGraphId(operationName) {
  if (!operationName) return 'unknown';
  return operationName.replace(/^agent\.graph\.run\s*/i, '');
}

function RunSegment({ run }) {
  useI18n();
  const interrupted = ['WAITING_USER', 'INTERRUPTED', 'REROUTE'].includes(
    String(run.outcome || '').toUpperCase()
  );
  return (
    <section
      data-testid="graph-run-segment"
      style={{
        border: '1px solid #e8e8e8',
        borderRadius: 8,
        background: '#fff',
        padding: '12px 14px',
      }}
    >
      <header style={{ display: 'flex', flexWrap: 'wrap', gap: 10, alignItems: 'center', marginBottom: 10 }}>
        <span style={{ color: '#1677ff', fontSize: 11, fontWeight: 800, letterSpacing: '.04em' }}>GRAPH RUN</span>
        <strong style={{ fontSize: 13, color: '#1f1f1f' }}>{run.graphId}</strong>
        {run.runId && <code style={{ fontSize: 10, color: '#595959' }} title={run.runId}>run {run.runId}</code>}
        <ExecutionStatusBadge status={run.outcome || 'OK'} compact />
        <span style={{ marginLeft: 'auto', fontSize: 11, color: '#595959', fontVariantNumeric: 'tabular-nums' }}>
          {formatDuration(run.durationMs)}
        </span>
      </header>

      {run.nodes.length > 0 ? (
        <div style={{ display: 'flex', flexDirection: 'column', alignItems: 'stretch', gap: 0, maxWidth: 420 }}>
          {run.nodes.map((n, i) => (
            <React.Fragment key={`${n.nodeId}-${i}`}>
              {i > 0 && <div style={connectorStyle}>↓</div>}
              <div
                data-testid="graph-node-card"
                style={{
                  border: '1px solid #e8e8e8',
                  borderTop: `3px solid ${getSpanKindMeta('GRAPH_NODE').color}`,
                  borderRadius: 6,
                  background: '#faf5ff',
                  padding: '8px 12px',
                }}
              >
                <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 8 }}>
                  <div style={{ fontSize: 12, fontWeight: 600, color: '#1f1f1f', wordBreak: 'break-all' }}>
                    {n.nodeId}
                  </div>
                  <div style={{ display: 'flex', gap: 8, fontSize: 10, color: '#737373', whiteSpace: 'nowrap' }}>
                    <span style={{ fontVariantNumeric: 'tabular-nums' }}>{formatDuration(n.durationMs)}</span>
                    {n.atomic > 0 && <span>{phrase("原子调用 ×")}{n.atomic}</span>}
                  </div>
                </div>
                <div style={{ marginTop: 4 }}>
                  <ExecutionStatusBadge status={n.outcome || 'OK'} compact />
                </div>
              </div>
            </React.Fragment>
          ))}
        </div>
      ) : (
        <div style={{ fontSize: 11, color: 'rgba(0,0,0,.45)' }}>{phrase("本轮无实际执行 Node Span")}</div>
      )}

      {interrupted && (
        <div style={interruptedStyle}>{phrase("⏸ 业务中断 · 等待用户补充（非系统错误）")}</div>
      )}
    </section>
  );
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

const connectorStyle = {
  display: 'flex',
  alignItems: 'center',
  justifyContent: 'center',
  padding: '2px 0',
  color: '#b37feb',
  fontSize: 14,
  fontWeight: 700,
  lineHeight: 1,
};

const interruptedStyle = {
  marginTop: 10,
  padding: '6px 10px',
  fontSize: 11,
  color: '#ad6800',
  background: '#fffbe6',
  border: '1px solid #ffe58f',
  borderRadius: 6,
};

export default GraphExecutionView;
