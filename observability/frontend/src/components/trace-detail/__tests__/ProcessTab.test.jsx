import React from 'react';
import { fireEvent, render, screen } from '@testing-library/react';
import TraceDetailDrawer from '../TraceDetailDrawer';

const spanTree = [{
  spanId: 'graph-run',
  parentSpanId: null,
  operationName: 'agent.graph.run bank.transfer',
  spanKind: 'GRAPH_RUN',
  graphId: 'bank.transfer',
  statusCode: 'OK',
  durationMs: 900,
  attributes: {},
  children: [{
    spanId: 'chat-call',
    parentSpanId: 'graph-run',
    operationName: 'chat qwen-plus',
    spanKind: 'GEN_AI',
    statusCode: 'OK',
    durationMs: 260,
    attributes: { 'gen_ai.request.model': 'qwen-plus' },
    children: [],
  }],
}];

const baseTrace = {
  traceId: 'trace-process-1',
  statusCode: 'OK',
  spanTree,
  waterfallSpans: [
    { spanId: 'graph-run', startOffsetMs: 0, durationMs: 900 },
    { spanId: 'chat-call', startOffsetMs: 60, durationMs: 260 },
  ],
  durationMs: 900,
};

function evidence(overrides = {}) {
  const now = Date.now();
  return {
    schemaVersion: '1',
    receivedAtMono: performance.now(),
    receivedAtWall: now,
    rttMs: 0,
    capabilities: {
      enabled: true,
      systems: [{ systemKey: 'crm', status: 'CAPTURED' }],
      channels: [{ channel: 'PLANNER', status: 'CAPTURED' }],
      nativeReasoning: 'NOT_PROVEN',
    },
    records: [{
      recordId: 'rec-plan',
      spanId: 'chat-call',
      sourceChannel: 'PLANNER',
      sourceKind: 'PLANNER',
      recordKind: 'PLAN_DECLARED',
      summary: '公开计划 · 转账参数抽取',
      data: { step_id: 'extract' },
      evidenceRefs: [{ kind: 'SPAN', ref: 'chat-call', available: true }],
      occurredAt: new Date(now - 800).toISOString(),
    }, {
      recordId: 'rec-rule',
      spanId: 'chat-call',
      sourceChannel: 'RULE',
      sourceKind: 'RULE',
      recordKind: 'RULE_EVALUATED',
      ruleId: 'R-TRANSFER-LIMIT',
      operator: 'GREATER_THAN',
      result: 'MATCH',
      actual: { amount: 5000 },
      expected: { limit: 10000 },
      occurredAt: new Date(now - 400).toISOString(),
    }],
    captureState: 'CAPTURED',
    reasonCodes: ['NONE'],
    limits: { maxRecordsPerTrace: 256, maxBytesPerTrace: 131072 },
    retention: {
      evaluatedAt: new Date(now).toISOString(),
      expiresAt: new Date(now + 7 * 24 * 3600 * 1000).toISOString(),
      templateVersion: 'v1',
    },
    ...overrides,
  };
}

async function openProcessTab(trace) {
  const utils = render(<TraceDetailDrawer trace={trace} visible onClose={() => {}} />);
  fireEvent.click(await screen.findByRole('tab', { name: '推理过程', exact: true }));
  return utils;
}

const TYPED = (value, type = 'TEXT') => ({ type, value });

function reasoningRecord(extraData = {}) {
  return {
    recordId: 'rec-reasoning',
    spanId: 'chat-call',
    sourceChannel: 'SPRING_MODEL',
    sourceKind: 'MODEL_STAGE',
    recordKind: 'REASONING_OBSERVED',
    summaryCode: 'INDEPENDENT_REASONING_OBSERVED',
    summary: '独立推理阶段元数据（来源未证明） · 片段 13',
    data: {
      content_state: TYPED('METADATA_ONLY'),
      observed_fragments: TYPED('13', 'INTEGER'),
      first_offset_ms: TYPED('30139', 'INTEGER'),
      last_offset_ms: TYPED('30200', 'INTEGER'),
      ...extraData,
    },
    occurredAt: new Date(Date.now() - 600).toISOString(),
  };
}

function readableData(source, text) {
  return {
    content_source: TYPED(source),
    content_text: TYPED(text),
    content_sha256: TYPED('a'.repeat(64)),
    content_redaction_version: TYPED('redact-v1'),
  };
}

test('三条能力表述各自带状态，SDK 原生映射恒为 NOT_PROVEN', async () => {
  await openProcessTab({ ...baseTrace, processEvidence: evidence() });

  expect(screen.getByTestId('tvd-tab-pr')).toBeInTheDocument();
  expect(screen.getByTestId('tvd-process-capture')).toHaveTextContent('CAPTURED');
  expect(screen.getByTestId('tvd-process-reasoning-metadata')).toHaveTextContent('供应商推理元数据：本 Trace 无可读记录');
  expect(screen.getByTestId('tvd-process-readable-content')).toHaveTextContent('可读推理摘要：本 Trace 无可读摘要');
  expect(screen.getByTestId('tvd-process-native-reasoning')).toHaveTextContent('SDK 原生映射：NOT_PROVEN');
  // 不再出现“平台不提供原生推理内容”这类与已观测事实冲突的表述。
  expect(screen.getByTestId('tvd-tab-pr')).not.toHaveTextContent('平台不提供原生推理内容');
  expect(screen.getByTestId('tvd-tab-pr')).not.toHaveTextContent('原生思维链');
  expect(screen.getByTestId('tvd-process-plan')).toHaveTextContent('公开计划');
  expect(screen.getByTestId('tvd-process-result')).toHaveTextContent('R-TRANSFER-LIMIT');
  expect(screen.getByTestId('tvd-tab-pr')).toHaveTextContent('PLANNER / PLANNER');
  expect(screen.getByTestId('tvd-tab-pr')).toHaveTextContent('SPAN:chat-call');
});

test('到期后隐藏记录且只说平台不再返回，不表述为已删除', async () => {
  const now = Date.now();
  await openProcessTab({
    ...baseTrace,
    processEvidence: evidence({
      retention: {
        evaluatedAt: new Date(now - 1000).toISOString(),
        expiresAt: new Date(now - 1000).toISOString(),
        templateVersion: 'v1',
      },
    }),
  });

  expect(screen.getByTestId('tvd-process-expired')).toHaveTextContent('平台不再返回');
  expect(screen.queryByText('公开计划 · 转账参数抽取')).not.toBeInTheDocument();
  expect(screen.getByTestId('tvd-tab-pr')).not.toHaveTextContent('已删除');
});

test('未请求过程视图时明确说明 includeProcess=false', async () => {
  await openProcessTab(baseTrace);
  expect(screen.getByTestId('tvd-process-unrequested')).toHaveTextContent('includeProcess=false');
});

test('缺少浏览器计时锚点时隐藏过程内容', async () => {
  await openProcessTab({
    ...baseTrace,
    processEvidence: evidence({ receivedAtMono: undefined, receivedAtWall: undefined }),
  });
  expect(screen.queryByTestId('tvd-process-plan')).not.toBeInTheDocument();
});

test('工具实际执行的风险分支和零追加条目可以直接阅读', async () => {
  const rule = {
    recordId: 'risk-rule', spanId: 'chat-call', sourceKind: 'RULE_RESULT',
    sourceChannel: 'SPRING_RULE', recordKind: 'RULE_EVALUATED',
    ruleId: 'SAA_RISK_BRANCH', operator: 'BRANCH_TAKEN', result: 'BRANCH_TAKEN',
    actual: TYPED('稳健'), data: { output_count: TYPED('0', 'INTEGER') },
  };
  await openProcessTab({ ...baseTrace, processEvidence: evidence({ records: [rule] }) });
  expect(screen.getByTestId('tvd-process-wealth-risk')).toHaveTextContent('命中「稳健」风险分支，实际追加 0 条产品');
  expect(screen.getByTestId('tvd-process-reasoning-metadata')).toHaveTextContent('无可读记录');
});

test('恢复前台时过期立即隐藏，系统时钟回拨也不恢复旧响应', async () => {
  const now = Date.now();
  const retention = {
    evaluatedAt: new Date(now).toISOString(),
    expiresAt: new Date(now + 60_000).toISOString(),
    templateVersion: 'v1',
  };
  await openProcessTab({ ...baseTrace, processEvidence: evidence({ retention, receivedAtWall: now }) });
  expect(screen.getByTestId('tvd-process-plan')).toBeInTheDocument();
  const clock = vi.spyOn(Date, 'now');
  try {
    clock.mockReturnValue(now + 60_000);
    fireEvent(window, new Event('pageshow'));
    expect(screen.getByTestId('tvd-process-capture')).toHaveTextContent('EXPIRED');
    expect(screen.queryByTestId('tvd-process-plan')).not.toBeInTheDocument();
    clock.mockReturnValue(now);
    fireEvent(window, new Event('pageshow'));
    expect(screen.queryByTestId('tvd-process-plan')).not.toBeInTheDocument();
  } finally {
    clock.mockRestore();
  }
});

test('METADATA_ONLY 只显示片段数与时间区间，不出现思考类文案或字符数/计时器', async () => {
  await openProcessTab({
    ...baseTrace,
    processEvidence: evidence({ records: [reasoningRecord()] }),
  });

  expect(screen.getByTestId('tvd-process-reasoning-metadata')).toHaveTextContent('已观测');
  const block = screen.getByTestId('tvd-reasoning-metadata-only');
  expect(block).toHaveTextContent('片段 13 段');
  expect(block).toHaveTextContent('+30.14s ~ +30.20s');
  for (const forbidden of ['思维链', '思考中', '正在推理', '字符', '计时']) {
    expect(block).not.toHaveTextContent(forbidden);
  }
  // 元数据层不展示可读摘要，也不把原始 data JSON 铺到页面上。
  expect(screen.queryByTestId('tvd-reasoning-text')).not.toBeInTheDocument();
  expect(screen.getByTestId('tvd-tab-pr')).not.toHaveTextContent('content_state');
});

test('READABLE_SUMMARY 的 VENDOR_SUMMARY 显示供应商摘要标注', async () => {
  await openProcessTab({
    ...baseTrace,
    processEvidence: evidence({
      records: [reasoningRecord({ content_state: TYPED('READABLE_SUMMARY'), ...readableData('VENDOR_SUMMARY', '供应商摘要示例') })],
    }),
  });

  const source = screen.getByTestId('tvd-reasoning-source');
  expect(source).toHaveTextContent('供应商摘要');
  expect(source).toHaveAttribute('data-source', 'VENDOR_SUMMARY');
  expect(source.className).toContain('vendor');
  expect(screen.getByTestId('tvd-reasoning-text')).toHaveTextContent('供应商摘要示例');
});

test('READABLE_SUMMARY 的 CAPTURE_SUMMARY 文案与视觉与供应商摘要可区分', async () => {
  await openProcessTab({
    ...baseTrace,
    processEvidence: evidence({
      records: [reasoningRecord({ content_state: TYPED('READABLE_SUMMARY'), ...readableData('CAPTURE_SUMMARY', '采集端摘要示例') })],
    }),
  });

  const source = screen.getByTestId('tvd-reasoning-source');
  expect(source).toHaveTextContent('采集端生成');
  expect(source).not.toHaveTextContent('供应商摘要');
  expect(source).toHaveAttribute('data-source', 'CAPTURE_SUMMARY');
  expect(source.className).toContain('capture');
  expect(source.className).not.toContain('vendor');
  expect(screen.getByTestId('tvd-reasoning-text')).toHaveTextContent('采集端摘要示例');
});
