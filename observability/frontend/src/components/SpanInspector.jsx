import { useI18n } from "../i18n/I18nProvider";
import { phrase } from "../i18n/phrases";
import React, { useState } from 'react';
import ExecutionStatusBadge from './ExecutionStatusBadge';
import { getSpanPresentation, safeAttributeEntries, maskSensitiveText } from '../utils/observabilityView';

/**
 * SpanInspector — v1.3 D2 两栏布局右栏：选中 span 的详情面板（Langfuse 式 Inspector）。
 *
 * - 头部：语义 chip + 名称 + 状态徽章 + spanId/runId；
 * - 指标行：耗时 / 开始偏移 / tokens / model；
 * - 输入/输出卡片：默认脱敏渲染（v1.3 D1 展示层开关），「显示原文」toggle 一键切 raw；
 * - 属性表：key-value（受控白名单 + 脱敏）。
 *
 * Props:
 * - span: SpanNodeVO（选中的 span）
 */
function SpanInspector({ span }) {
  useI18n();
  const [showRaw, setShowRaw] = useState(false);

  if (!span) {
    return (
      <div style={emptyStyle}>{phrase("未选中 Span——点击左侧行查看详情")}</div>
    );
  }

  const presentation = getSpanPresentation(span);
  const attributes = span.attributes || {};
  const status = span.outcome || (span.statusCode === 'UNSET' ? 'OK' : span.statusCode) || 'OK';
  const hasIo = (span.ioPrompt && span.ioPrompt.trim()) || (span.ioResponse && span.ioResponse.trim());
  const inputTokens = Number(attributes['ai.token.input'] || 0);
  const outputTokens = Number(attributes['ai.token.output'] || 0);
  const model = attributes['gen_ai.request.model'] || attributes['gen_ai.response.model'];

  return (
    <div data-testid="span-inspector" style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
      {/* 头部：语义 chip + 名称 + 状态 */}
      <div style={{ display: 'flex', flexWrap: 'wrap', gap: 8, alignItems: 'center' }}>
        <span style={{
          fontSize: 10,
          fontWeight: 800,
          letterSpacing: '.04em',
          color: presentation.accent,
          background: presentation.background,
          padding: '2px 8px',
          borderRadius: 4,
        }}>
          {presentation.label}
        </span>
        <strong style={{ fontSize: 14, color: '#1f1f1f', wordBreak: 'break-word' }}>
          {presentation.title}
        </strong>
        <ExecutionStatusBadge status={status} compact />
      </div>
      {(span.spanId || span.graphRunId) && (
        <div style={{ display: 'flex', gap: 12, fontSize: 10, color: '#8c8c8c' }}>
          {span.spanId && <span>span <code>{span.spanId}</code></span>}
          {span.graphRunId && <span>run <code>{span.graphRunId}</code></span>}
        </div>
      )}

      {/* 指标行 */}
      <div style={{ display: 'flex', flexWrap: 'wrap', gap: 8 }}>
        <MetricPill label={phrase("耗时")} value={formatDuration(span.durationMs)} />
        {model && <MetricPill label={phrase("模型")} value={model} />}
        {(inputTokens > 0 || outputTokens > 0) && (
          <MetricPill label="Tokens" value={`↑${inputTokens} ↓${outputTokens}`} />
        )}
        {span.operationName && span.operationName !== presentation.title && (
          <MetricPill label="operation" value={span.operationName} mono />
        )}
      </div>

      {/* 输入/输出卡片：默认脱敏 + 显示原文 toggle（v1.3 D1 展示层开关） */}
      {hasIo ? (
        <div>
          <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', marginBottom: 6 }}>
            <span style={{ fontSize: 12, fontWeight: 600 }}>{phrase("输入 / 输出")}</span>
            <button
              type="button"
              onClick={() => setShowRaw((v) => !v)}
              aria-pressed={showRaw}
              data-testid="io-raw-toggle"
              style={showRaw ? rawToggleActiveStyle : rawToggleStyle}
            >
              {showRaw ? phrase("🔒 隐藏原文") : phrase("👁 显示原文")}
            </button>
          </div>
          <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
            <IoBlock
              label={phrase("输入（提示词 / 上下文 / 用户输入）")}
              text={span.ioPrompt}
              showRaw={showRaw}
              tone="input"
            />
            <IoBlock
              label={phrase("输出（模型返回）")}
              text={span.ioResponse}
              showRaw={showRaw}
              tone="output"
            />
          </div>
        </div>
      ) : (
        <div style={{ fontSize: 11, color: 'rgba(0,0,0,.45)' }}>{phrase("该 Span 无输入/输出原文（治理开关关闭或非 LLM/轮次级 span）")}</div>
      )}

      {/* 属性表 */}
      <div>
        <div style={{ fontSize: 12, fontWeight: 600, marginBottom: 6 }}>{phrase("属性")}</div>
        {safeAttributeEntries(attributes).length > 0 ? (
          <dl style={{
            display: 'grid',
            gridTemplateColumns: 'max-content minmax(0, 1fr)',
            gap: '3px 10px',
            fontSize: 10,
            margin: 0,
          }}>
            {safeAttributeEntries(attributes).map(([key, value]) => (
              <React.Fragment key={key}>
                <dt style={{ color: '#8c8c8c' }}>{key}</dt>
                <dd style={{ margin: 0, color: '#434343', wordBreak: 'break-word' }}>{value}</dd>
              </React.Fragment>
            ))}
          </dl>
        ) : (
          <div style={{ fontSize: 11, color: 'rgba(0,0,0,.45)' }}>{phrase("无可展示属性")}</div>
        )}
      </div>
    </div>
  );
}

function IoBlock({ label, text, showRaw, tone }) {
  useI18n();
  const isInput = tone === 'input';
  return (
    <div
      data-testid={`span-inspector-io-${tone}`}
      style={{
        borderRadius: 6,
        padding: '8px 10px',
        background: isInput ? '#f6f8ff' : '#f6fff6',
        borderLeft: `3px solid ${isInput ? '#1677ff' : '#52c41a'}`,
      }}
    >
      <div style={{ fontSize: 10, fontWeight: 700, color: isInput ? '#1677ff' : '#52c41a', marginBottom: 4 }}>
        {isInput ? '📥' : '📤'} {label}
      </div>
      <div style={{
        fontSize: 11,
        color: '#1a1a1a',
        whiteSpace: 'pre-wrap',
        wordBreak: 'break-word',
        lineHeight: 1.6,
        maxHeight: 280,
        overflowY: 'auto',
      }}>
        {text ? (showRaw ? text : maskSensitiveText(text)) : '—'}
      </div>
    </div>
  );
}

function MetricPill({ label, value, mono }) {
  useI18n();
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
      <span style={{ color: '#1f1f1f', fontWeight: 600, fontFamily: mono ? '"JetBrains Mono", monospace' : undefined }}>
        {value}
      </span>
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
};

const rawToggleStyle = {
  border: '1px solid #d9d9d9',
  borderRadius: 4,
  background: '#fff',
  color: '#595959',
  fontSize: 11,
  padding: '2px 10px',
  cursor: 'pointer',
};

const rawToggleActiveStyle = {
  ...rawToggleStyle,
  color: '#ad6800',
  background: '#fffbe6',
  borderColor: '#ffe58f',
};

export default SpanInspector;
