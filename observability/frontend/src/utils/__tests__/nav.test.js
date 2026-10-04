import { beforeEach, describe, expect, test, vi } from 'vitest';
import { itab, openSessionReplay, openTraceDetail, registerNavigate } from '../nav';
import { setObsAiInsightsEnabled } from '../../lib/obsSettings';

beforeEach(() => {
  setObsAiInsightsEnabled(true);
});

describe('nav paths align with Sidebar', () => {
  test('itab and session replay use /insight and /session', () => {
    const navigate = vi.fn();
    registerNavigate(navigate);
    itab('diagnosis');
    expect(navigate).toHaveBeenCalledWith('/insight');
    openSessionReplay('s1');
    expect(navigate).toHaveBeenCalledWith('/session?restoreSessionId=s1');
  });

  test('Trace opened from Session Replay carries a return context', () => {
    const navigate = vi.fn();
    registerNavigate(navigate);

    openTraceDetail('trace-1', { returnTo: 'session', sessionId: 'session-1' });

    expect(navigate).toHaveBeenCalledWith(
      '/trace?traceId=trace-1&returnTo=session&returnSessionId=session-1',
    );
  });
});

describe('AI 洞察显隐开关对深链的兜底拦截', () => {
  test('关闭时 itab 不跳转也不广播 TAB', () => {
    setObsAiInsightsEnabled(false);
    const navigate = vi.fn();
    const onTab = vi.fn();
    registerNavigate(navigate);
    window.addEventListener('ai-insights:tab', onTab);

    itab('diagnosis');

    expect(navigate).not.toHaveBeenCalled();
    expect(onTab).not.toHaveBeenCalled();
    window.removeEventListener('ai-insights:tab', onTab);
  });

  test('重新打开后 itab 恢复正常', () => {
    setObsAiInsightsEnabled(false);
    setObsAiInsightsEnabled(true);
    const navigate = vi.fn();
    registerNavigate(navigate);

    itab('diagnosis');

    expect(navigate).toHaveBeenCalledWith('/insight');
  });
});
