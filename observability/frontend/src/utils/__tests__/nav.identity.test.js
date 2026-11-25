import { beforeEach, describe, expect, test, vi } from 'vitest';
import { on, openSessionReplay, openTraceDetail, registerNavigate } from '../nav';

/**
 * T5-D（设计 72 §N.7.1/§N.10.1 归属与导航）：
 * Trace↔Replay↔Log 导航必须传递完整已知身份（systemKey/producer）；
 * 无身份的旧调用保持旧 URL/事件形态（兼容），有身份则完整保全。
 */

describe('openTraceDetail 身份保全（§N.7.1）', () => {
  let navigate;
  beforeEach(() => {
    navigate = vi.fn();
    registerNavigate(navigate);
  });

  test('returnContext 带三元组时 URL 保全 returnSystemKey/returnProducer', () => {
    openTraceDetail('trace-1', {
      returnTo: 'session',
      sessionId: 'sess-1',
      systemKey: 'crm',
      producer: 'producer-a',
    });

    expect(navigate).toHaveBeenCalledWith(
      '/trace?traceId=trace-1&returnTo=session&returnSessionId=sess-1&returnSystemKey=crm&returnProducer=producer-a',
    );
  });

  test('无身份 returnContext 保持旧 URL 形态（兼容）', () => {
    openTraceDetail('trace-1', { returnTo: 'session', sessionId: 'session-1' });

    expect(navigate).toHaveBeenCalledWith(
      '/trace?traceId=trace-1&returnTo=session&returnSessionId=session-1',
    );
  });

  test('request attempt Trace URL keeps both source scope and return identity', () => {
    openTraceDetail('shared-trace', {
      returnTo: 'session', sessionId: 'sess-1', systemKey: 'crm', producer: 'producer-a', sourceSystemKey: 'crm',
    });
    expect(navigate).toHaveBeenCalledWith(
      '/trace?traceId=shared-trace&systemKey=crm&returnTo=session&returnSessionId=sess-1&returnSystemKey=crm&returnProducer=producer-a',
    );
  });

  test('trace:open 事件广播完整 returnContext 三元组', () => {
    const handler = vi.fn();
    const off = on('trace:open', handler);

    openTraceDetail('trace-1', {
      returnTo: 'session',
      sessionId: 'sess-1',
      systemKey: 'crm',
      producer: 'producer-a',
    });

    expect(handler).toHaveBeenCalledTimes(1);
    const detail = handler.mock.calls[0][0].detail;
    expect(detail).toEqual({
      traceId: 'trace-1',
      returnContext: {
        returnTo: 'session',
        sessionId: 'sess-1',
        systemKey: 'crm',
        producer: 'producer-a',
      },
    });
    off();
  });
});

describe('openSessionReplay 身份保全（§N.7.1）', () => {
  let navigate;
  beforeEach(() => {
    navigate = vi.fn();
    registerNavigate(navigate);
  });

  test('带身份时 session:replay 事件 detail 携带三元组并跳转 /session', () => {
    const handler = vi.fn();
    const off = on('session:replay', handler);

    openSessionReplay('sess-1', { systemKey: 'crm', producer: 'producer-a' });

    expect(handler).toHaveBeenCalledTimes(1);
    expect(handler.mock.calls[0][0].detail).toEqual({
      sessionId: 'sess-1',
      systemKey: 'crm',
      producer: 'producer-a',
    });
    expect(navigate).toHaveBeenCalledWith('/session?sessionId=sess-1&systemKey=crm&producer=producer-a');
    off();
  });

  test('无身份时 detail 只含 sessionId（兼容，不注入假身份）', () => {
    const handler = vi.fn();
    const off = on('session:replay', handler);

    openSessionReplay('s1');

    expect(handler).toHaveBeenCalledTimes(1);
    expect(handler.mock.calls[0][0].detail).toEqual({ sessionId: 's1' });
    expect(navigate).toHaveBeenCalledWith('/session?restoreSessionId=s1');
    off();
  });
});
