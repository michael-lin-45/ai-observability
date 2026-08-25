import React from 'react';
import ExecutionStatusBadge from './ExecutionStatusBadge';
import { getSpanPresentation, safeAttributeEntries } from '../utils/observabilityView';

/**
 * Semantic span tree for the real execution hierarchy returned by the API.
 * It never synthesizes planned Graph nodes: only nodes present in `children` render.
 */
function SpanTree({ nodes = [], reRouted = false, reRoutePath = '' }) {
  if (!Array.isArray(nodes) || nodes.length === 0) {
    return <div style={emptyStyle}>暂无 Span 数据</div>;
  }

  return (
    <div aria-label="Graph Span 树" style={{ display: 'flex', flexDirection: 'column', gap: 10 }}>
      {reRouted && (
        <div style={rerouteStyle}>
          <strong>发生重新路由</strong>
          <span>{reRoutePath || '本轮包含多个 Graph Run，请按 run ID 分段查看。'}</span>
        </div>
      )}
      {nodes.map((node, index) => (
        <SpanTreeNode key={node.spanId || `${node.operationName}-${index}`} node={node} depth={0} />
      ))}
    </div>
  );
}

function SpanTreeNode({ node, depth }) {
  const presentation = getSpanPresentation(node);
  const children = Array.isArray(node.children) ? node.children : [];
  const status = node.outcome || (node.statusCode === 'UNSET' ? 'OK' : node.statusCode) || 'OK';
  const attributes = safeAttributeEntries(node.attributes);

  return (
    <div style={{ position: 'relative', marginLeft: depth ? 22 : 0 }}>
      {depth > 0 && (
        <span aria-hidden="true" style={branchStyle} />
      )}
      <article
        data-span-kind={presentation.kind}
        style={{
          border: '1px solid #e8e8e8',
          borderLeft: `4px solid ${presentation.accent}`,
          borderRadius: 8,
          background: presentation.background,
          padding: '10px 12px',
          boxShadow: '0 1px 2px rgba(0,0,0,.02)',
        }}
      >
        <div style={{ display: 'flex', justifyContent: 'space-between', gap: 12, alignItems: 'flex-start' }}>
          <div style={{ minWidth: 0 }}>
            <div style={{ display: 'flex', gap: 8, alignItems: 'center', flexWrap: 'wrap' }}>
              <span style={{ color: presentation.accent, fontSize: 10, fontWeight: 800, letterSpacing: '.04em' }}>
                {presentation.label}
              </span>
              <strong style={{ fontSize: 13, color: '#1f1f1f', wordBreak: 'break-word' }}>
                {presentation.title}
              </strong>
              <ExecutionStatusBadge status={status} compact />
            </div>
            <div style={{ display: 'flex', flexWrap: 'wrap', gap: 12, marginTop: 6, color: '#737373', fontSize: 10 }}>
              {node.graphRunId && <Identifier label="run" value={node.graphRunId} />}
              {node.spanId && <Identifier label="span" value={node.spanId} />}
              {node.kind && <span>OTel {node.kind}</span>}
            </div>
          </div>
          <span style={{ fontSize: 11, color: '#595959', fontVariantNumeric: 'tabular-nums', whiteSpace: 'nowrap' }}>
            {formatDuration(node.durationMs)}
          </span>
        </div>

        {attributes.length > 0 && (
          <dl style={{ display: 'grid', gridTemplateColumns: 'max-content minmax(0, 1fr)', gap: '3px 10px', margin: '9px 0 0', fontSize: 10 }}>
            {attributes.map(([key, value]) => (
              <React.Fragment key={key}>
                <dt style={{ color: '#8c8c8c' }}>{key}</dt>
                <dd style={{ margin: 0, color: '#434343', wordBreak: 'break-word' }}>{value}</dd>
              </React.Fragment>
            ))}
          </dl>
        )}
      </article>

      {children.length > 0 && (
        <div style={{ display: 'flex', flexDirection: 'column', gap: 8, marginTop: 8 }}>
          {children.map((child, index) => (
            <SpanTreeNode key={child.spanId || `${child.operationName}-${index}`} node={child} depth={depth + 1} />
          ))}
        </div>
      )}
    </div>
  );
}

function Identifier({ label, value }) {
  return (
    <span>
      {label}{' '}
      <code title={value} style={{ color: '#595959' }}>{value}</code>
    </span>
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

const rerouteStyle = {
  display: 'flex',
  flexDirection: 'column',
  gap: 3,
  padding: '9px 12px',
  color: '#874d00',
  background: '#fffbe6',
  border: '1px solid #ffe58f',
  borderRadius: 8,
  fontSize: 11,
};

const branchStyle = {
  position: 'absolute',
  left: -13,
  top: -8,
  width: 12,
  height: 22,
  borderLeft: '1px solid #d9d9d9',
  borderBottom: '1px solid #d9d9d9',
  borderBottomLeftRadius: 6,
};

export default SpanTree;
