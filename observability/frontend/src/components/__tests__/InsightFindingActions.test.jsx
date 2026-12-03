import React from 'react';
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, test, vi } from 'vitest';

/**
 * P3 人工处置与留痕用例（设计 39 §6 第 4 步）。
 *
 * 钉住四条最容易做错的性质：
 *   ① 幂等：失败后重试复用同一个 `eventId`，不留两条痕；
 *   ② 三态：读取留痕失败 ⇒ 说「留痕未取到」，**不是** 0 条；
 *   ③ 处理时长：`null` 不等于 0（历史参考行没有起点时不得显示 0 秒）；
 *   ④ 跳转留痕不挡跳转本身。
 */

const mocks = vi.hoisted(() => ({
  fetchInsightAudit: vi.fn(),
  recordInsightAudit: vi.fn(),
}));

vi.mock('../../api/client', () => mocks);

// eslint-disable-next-line import/first
import { InsightFindingActions, formatDuration } from '../InsightFindingActions';
// eslint-disable-next-line import/first
import { AuthContext } from '../../security/AuthContext';
import { setObsDisplayOptions } from '../../hooks/useObsDisplayOption';

const LINKS = [
  { kind: 'metric-catalog', label: '在指标实时监控中查看 RUN-001', href: '/catalog?metricId=RUN-001' },
];

function renderActions(over = {}) {
  return render(
    <InsightFindingActions
      findingId="AIINS-RUN-001-P95"
      findingKind="CURRENT"
      metricId="RUN-001"
      ruleId="RULE-RUN-001-P95"
      snapshotId="snap-1"
      detectedAt="2026-09-18T01:00:00Z"
      links={LINKS}
      {...over}
    />,
  );
}

beforeEach(() => {
  Object.values(mocks).forEach((m) => m.mockReset());
  mocks.fetchInsightAudit.mockResolvedValue({
    findingId: 'AIINS-RUN-001-P95', hasAny: false, eventCount: 0, handled: false,
    handlingSeconds: null, handlingNote: '尚无人工处置动作，不计处理时长', events: [],
  });
  mocks.recordInsightAudit.mockResolvedValue({ recorded: true, event: { action: 'CONFIRMED' } });
});

describe('P3 处置动作与留痕', () => {
  test('确认动作带上完整命中上下文，且动作名走服务端约定的大写枚举', async () => {
    renderActions();

    fireEvent.click(await screen.findByTestId('finding-action-AIINS-RUN-001-P95-CONFIRMED'));

    await waitFor(() => expect(mocks.recordInsightAudit).toHaveBeenCalledTimes(1));
    const payload = mocks.recordInsightAudit.mock.calls[0][0];
    expect(payload.action).toBe('CONFIRMED');
    expect(payload.findingId).toBe('AIINS-RUN-001-P95');
    expect(payload.findingKind).toBe('CURRENT');
    expect(payload.metricId).toBe('RUN-001');
    expect(payload.ruleId).toBe('RULE-RUN-001-P95');
    expect(payload.snapshotId).toBe('snap-1');
    expect(payload.detectedAt).toBe('2026-09-18T01:00:00Z');
    expect(payload.eventId).toBeTruthy();
  });

  test('写入失败后重试必须复用同一个 eventId（否则一次网络抖动留下两条痕）', async () => {
    setObsDisplayOptions({ showInsightDiagnostics: false });
    mocks.recordInsightAudit.mockRejectedValueOnce(new Error('network down'));
    renderActions();

    const button = await screen.findByTestId('finding-action-AIINS-RUN-001-P95-CONFIRMED');
    fireEvent.click(button);
    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('暂未确认保存结果，请重试。');
    expect(alert).not.toHaveTextContent('network down');
    act(() => setObsDisplayOptions({ showInsightDiagnostics: true }));
    expect(alert).toHaveTextContent('保存错误详情：network down');
    act(() => setObsDisplayOptions({ showInsightDiagnostics: false }));

    fireEvent.click(button);
    await waitFor(() => expect(mocks.recordInsightAudit).toHaveBeenCalledTimes(2));

    const [first, second] = mocks.recordInsightAudit.mock.calls.map((call) => call[0]);
    expect(second.eventId).toBe(first.eventId);
  });

  test('两次不同动作各有独立 eventId（幂等键按动作区分，不能互相顶掉）', async () => {
    renderActions();

    fireEvent.click(await screen.findByTestId('finding-action-AIINS-RUN-001-P95-CONFIRMED'));
    await waitFor(() => expect(mocks.recordInsightAudit).toHaveBeenCalledTimes(1));
    fireEvent.click(screen.getByTestId('finding-action-AIINS-RUN-001-P95-REJECTED'));
    await waitFor(() => expect(mocks.recordInsightAudit).toHaveBeenCalledTimes(2));

    const [first, second] = mocks.recordInsightAudit.mock.calls.map((call) => call[0]);
    expect(second.eventId).not.toBe(first.eventId);
    expect(second.action).toBe('REJECTED');
  });

  test('读取留痕失败时说「留痕未取到」，不得渲染成「0 条」', async () => {
    mocks.fetchInsightAudit.mockRejectedValue(new Error('audit down'));
    renderActions();

    await waitFor(() => expect(screen.getByTestId('finding-actions-AIINS-RUN-001-P95').getAttribute('data-load-error')).toBe('1'));
    const line = screen.getByTestId('finding-audit-AIINS-RUN-001-P95');
    expect(line.textContent).toMatch(/留痕未取到/);
    expect(line.textContent).toMatch(/不代表没有留痕/);
    expect(line.textContent).not.toMatch(/0 条留痕/);
    // 「就绪数」这类已定论的数在这种状态下必须缺省（空串），而不是 0
    expect(screen.getByTestId('finding-actions-AIINS-RUN-001-P95').getAttribute('data-event-count')).toBe('');
  });

  test('处理时长按秒呈现；没有起点时显示说明而不是 0 秒', async () => {
    mocks.fetchInsightAudit.mockResolvedValue({
      findingId: 'AIINS-RUN-001-P95', hasAny: true, eventCount: 2, handled: true,
      handlingSeconds: null, handlingNote: '命中时刻未知，无法计算处理时长', events: [],
    });
    renderActions();

    await waitFor(() => expect(screen.getByTestId('finding-actions-AIINS-RUN-001-P95').getAttribute('data-event-count')).toBe('2'));
    expect(screen.getByTestId('finding-audit-AIINS-RUN-001-P95').textContent).toMatch(/命中时刻未知/);
    expect(screen.getByTestId('finding-audit-AIINS-RUN-001-P95').textContent).not.toMatch(/处理时长 0 秒/);
  });

  test('有处理时长时给出可读值并挂到 data 属性上', async () => {
    mocks.fetchInsightAudit.mockResolvedValue({
      findingId: 'AIINS-RUN-001-P95', hasAny: true, eventCount: 1, handled: true,
      handlingSeconds: 3720, handlingNote: null, events: [],
    });
    renderActions();

    await waitFor(() => expect(screen.getByTestId('finding-actions-AIINS-RUN-001-P95').getAttribute('data-handling-seconds')).toBe('3720'));
    expect(screen.getByTestId('finding-audit-AIINS-RUN-001-P95').textContent).toMatch(/处理时长 1 小时 2 分/);
  });

  test('点下钻先记 NAVIGATED 留痕再跳转；留痕写失败也照样跳转', async () => {
    mocks.recordInsightAudit.mockRejectedValue(new Error('audit down'));
    const onNavigate = vi.fn();
    renderActions({ onNavigate });

    fireEvent.click(await screen.findByRole('button', { name: '在指标实时监控中查看 RUN-001' }));

    await waitFor(() => expect(onNavigate).toHaveBeenCalledWith('/catalog?metricId=RUN-001'));
    expect(mocks.recordInsightAudit.mock.calls[0][0].action).toBe('NAVIGATED');
  });

  test('无 OBS_INSIGHT_ACTION 权限（如 VIEWER）点下钻直接跳转，不调用留痕写入接口', async () => {
    const onNavigate = vi.fn();
    const viewerAuth = {
      status: 'authenticated',
      user: { username: 'viewer', permissions: ['OBS_INSIGHT_READ'] },
      permissions: ['OBS_INSIGHT_READ'],
      isLegacy: false,
      featureFlags: { aiInsights: true, redactUserData: false },
      hasPermission: (code) => code === 'OBS_INSIGHT_READ',
    };

    render(
      <AuthContext.Provider value={viewerAuth}>
        <InsightFindingActions
          findingId="AIINS-RUN-001-P95"
          findingKind="CURRENT"
          metricId="RUN-001"
          ruleId="RULE-RUN-001-P95"
          snapshotId="snap-1"
          detectedAt="2026-09-18T01:00:00Z"
          links={LINKS}
          onNavigate={onNavigate}
        />
      </AuthContext.Provider>,
    );

    const drilldown = await screen.findByRole('button', { name: '在指标实时监控中查看 RUN-001' });
    drilldown.focus();
    expect(drilldown).toHaveFocus();
    fireEvent.click(drilldown);

    await waitFor(() => expect(onNavigate).toHaveBeenCalledWith('/catalog?metricId=RUN-001'));
    expect(mocks.recordInsightAudit).not.toHaveBeenCalled();
    expect(screen.queryByTestId('finding-audit-error-AIINS-RUN-001-P95')).not.toBeInTheDocument();
  });

  test('formatDuration 的三档边界', () => {
    expect(formatDuration(null)).toBe('—');
    expect(formatDuration(45)).toBe('45 秒');
    expect(formatDuration(90)).toBe('1 分 30 秒');
    expect(formatDuration(3600)).toBe('1 小时 0 分');
  });
});
