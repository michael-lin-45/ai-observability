import React from 'react';
import { afterEach, expect, test, vi } from 'vitest';
import { render, screen } from '@testing-library/react';
import SessionDetailModal from '../components/SessionDetailModal';
import { setActiveLocale } from './locale';

vi.mock('../api/client', () => ({ submitSatisfaction: vi.fn() }));
afterEach(() => setActiveLocale('zh-CN'));

for (const [locale, expected] of [['en-US', '2 switches'], ['zh-CN', '2 次']]) {
  test(`session summary count follows ${locale} while history and identifiers stay verbatim`, () => {
    setActiveLocale(locale);
    const session = { sessionId: 'summary-locale', status: 'completed', turns: [{ turnNumber: 1,
      userMessage: '用户原文保留', aiMessage: '历史中文回答保留', traceId: 'trace-unchanged' }],
      summary: { intentFlow: 'WEALTH → BILL', domainSwitches: 2, totalDuration: '1.5s', totalTokens: 120 } };
    const original = JSON.stringify(session);
    render(<SessionDetailModal visible session={session} onClose={vi.fn()} onTraceClick={vi.fn()} />);
    expect(screen.getByText(expected)).toBeInTheDocument();
    expect(screen.getByText('历史中文回答保留')).toBeInTheDocument();
    expect(screen.getByText('用户原文保留')).toBeInTheDocument();
    expect(screen.getByText('WEALTH → BILL')).toBeInTheDocument();
    expect(screen.getByText('trace-unchanged')).toBeInTheDocument();
    expect(JSON.stringify(session)).toBe(original);
  });
}
