/**
 * M16 / M17：已有 Trace 详情页验证到期边界及页面泄漏检测。
 * 恢复副本与清理标记管理视图仍无运行入口。不能用详情抽屉的结果替代这些待办。
 */
import React from 'react';
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it } from 'vitest';
import TraceDetailDrawer from '../../components/trace-detail/TraceDetailDrawer';
import { setObsDisplayOptions } from '../../hooks/useObsDisplayOption';

const canary = 'PROC_PRIVATE_REASONING_CANARY_V1';
const countLeaks = () => document.body.outerHTML.split(canary).length - 1;

afterEach(() => {
  cleanup();
  setObsDisplayOptions(null);
});

async function openDetail(lifetimeMs) {
  const now = Date.now();
  const trace = {
    traceId: 'maintenance-visibility',
    statusCode: 'OK',
    durationMs: 40,
    spanTree: [{ spanId: 'chat-call', parentSpanId: null, operationName: 'chat support',
      spanKind: 'GEN_AI', statusCode: 'OK', durationMs: 40, attributes: {}, children: [] }],
    waterfallSpans: [{ spanId: 'chat-call', startOffsetMs: 0, durationMs: 40 }],
    processEvidence: {
      schemaVersion: '1', receivedAtMono: performance.now(), receivedAtWall: now, rttMs: 0,
      captureState: 'CAPTURED', reasonCodes: [], capabilities: { enabled: true },
      retention: { evaluatedAt: new Date(now).toISOString(), expiresAt: new Date(now + lifetimeMs).toISOString() },
      records: [{
        spanId: 'chat-call', recordId: 'record-1', recordKind: 'REASONING_OBSERVED',
        occurredAt: new Date(now - 1000).toISOString(), sourceChannel: 'SPRING_MODEL', sourceKind: 'MODEL_STAGE',
        data: {
          content_state: { type: 'TEXT', value: 'METADATA_ONLY' },
          observed_fragments: { type: 'INTEGER', value: '3' },
          content_text: { type: 'TEXT', value: canary },
        },
      }],
    },
  };
  setObsDisplayOptions({ showReasoningDiagnostics: true });
  render(<TraceDetailDrawer trace={trace} visible onClose={() => {}} />);
  fireEvent.click(await screen.findByRole('tab', { name: '推理过程', exact: true }));
  expect(screen.getByTestId('tvd-tab-pr')).toBeVisible();
}

describe('M16 / M17 Trace 详情抽屉', () => {
  it('M17-P2 同一检测器能发现页面文本和隐藏属性内故意注入的哨兵', () => {
    const { unmount } = render(<div title={canary}>{canary}</div>);
    expect(countLeaks()).toBe(2);
    unmount();
    expect(countLeaks()).toBe(0);
  });

  it('M17-P1 未到期的元数据记录显示真实片段数，页面 DOM 中无私有哨兵', async () => {
    await openDetail(60_000);
    expect(screen.getByTestId('tvd-reasoning-metadata-only')).toHaveTextContent('片段 3 段');
    expect(screen.queryByTestId('tvd-process-expired')).not.toBeInTheDocument();
    expect(countLeaks()).toBe(0);
  });

  it.each([0, -1000])('M16-P2 有效期还剩 %i ms 时不渲染过程，不声称已删除', async remaining => {
    await openDetail(remaining);
    expect(screen.getByTestId('tvd-process-expired')).toHaveTextContent('平台不再返回');
    expect(screen.queryByTestId('tvd-reasoning-metadata-only')).not.toBeInTheDocument();
    expect(screen.getByTestId('tvd-tab-pr')).not.toHaveTextContent(/已删除|已擦除/);
    expect(countLeaks()).toBe(0);
  });
});

describe('M16 页面面（NOT_RUN：维护/恢复 UI 未实现）', () => {
  it.todo('M16-P1 页面只读查询恢复副本时显示普通事实，不出现到期过程正文');
  it.todo('M16-P3 不接受路径穿越/符号链接/膨胀 zip 的恢复副本路径');
  it.todo('M16-P4 拒绝/失败/404 分支文案可读且不泄露服务端路径与凭据');
});

describe('M17 清理标记管理页（NOT_RUN：未实现）', () => {
  it.todo('M17-P3 公开 marker 的逻辑移除不得表述为磁盘擦除');
});
