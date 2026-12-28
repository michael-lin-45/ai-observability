import React from 'react';
import { render, screen } from '@testing-library/react';
import TraceTable from '../TraceTable';

const trace = {
  traceId: '6a966c487c74f86abcdef1234567890',
  timestamp: '2026-09-09T12:40:28Z',
  sessionId: 'sff85d3fef',
  userId: 'ui-user-1',
  intent: 'ORCHESTRATION',
  agentChain: 'WealthPurchase',
  durationMs: 18100,
  ttftMs: 17000,
  tokenTotal: 13200,
  statusCode: 'OK',
};

test.each([['UNSET','未知'],['WAITING_USER','等待用户补充'],['CANCELLED','已取消']])(
  'does not render %s as success', (statusCode, label) => {
    render(<TraceTable traces={[{ ...trace, statusCode }]} onViewDetail={() => {}} />);
    expect(screen.getByText(label)).toBeInTheDocument();
    expect(screen.queryByText('正常')).toBeNull();
  });

test('the explicit final business intent takes precedence over intermediate routing decisions', () => {
  render(<TraceTable traces={[{ ...trace, finalIntent: 'UNSUPPORTED', intentSequence: 'CHAT->UNKNOWN' }]} onViewDetail={() => {}} />);
  expect(screen.getByText('UNSUPPORTED')).toBeInTheDocument();
  expect(screen.queryByText('UNKNOWN')).toBeNull();
});

test('shows the last observed intent when there is no explicit result', () => {
  render(<TraceTable traces={[{ ...trace, intentSequence: 'ORCHESTRATION->BILL_ACCOUNT_QUERY' }]} onViewDetail={() => {}} />);
  expect(screen.queryByText('ORCHESTRATION')).toBeNull();
  expect(screen.getByText('BILL_ACCOUNT_QUERY')).toBeInTheDocument();
});

test('detail opener can receive keyboard focus for accessible close restoration', () => {
  render(<TraceTable traces={[trace]} onViewDetail={() => {}} />);
  const opener = screen.getByTestId('trace-open-detail');
  opener.focus();
  expect(opener).toHaveFocus();
});

test('unavailable E2E cannot display a legacy positive duration as a measurement', () => {
  render(<TraceTable traces={[{ ...trace, durationMs: 517, durationStatus: 'UNAVAILABLE', durationReason: 'CLOCK_SKEW' }]} onViewDetail={() => {}} />);
  expect(screen.getByText('不可用')).toHaveAttribute('title', 'CLOCK_SKEW');
  expect(screen.queryByText('517ms')).not.toBeInTheDocument();
});

test('a genuine measured zero is still 0ms', () => {
  render(<TraceTable traces={[{ ...trace, durationMs: 0, durationStatus: 'AVAILABLE' }]} onViewDetail={() => {}} />);
  expect(screen.getByText('0ms')).toBeInTheDocument();
});

test('跨系统列表每行可辨真实system归属，不增加表宽', () => {
  const { container } = render(<TraceTable traces={[{ ...trace, systemKey: 'crm' }]} onViewDetail={() => {}} />);
  expect(screen.getByLabelText('系统归属：crm')).toHaveTextContent('crm');
  expect(container.querySelectorAll('col')).toHaveLength(11);
});

test('column widths fit the table and preserve complete time/status/action affordances', () => {
  const { container } = render(
    <TraceTable traces={[trace]} onViewDetail={() => {}} loading={false} />,
  );

  const widths = [...container.querySelectorAll('col')]
    .map((col) => Number.parseFloat(col.style.width));
  expect(widths.reduce((sum, width) => sum + width, 0)).toBe(100);

  const timeText = '2026/09/09 20:40:28';
  const timeCell = screen.getByText(timeText).closest('td');
  expect(timeCell).toHaveAttribute('title', timeText);
  expect(screen.getByText('正常')).toBeInTheDocument();
  expect(screen.getByRole('columnheader', { name: '操作' })).toBeInTheDocument();
  expect(screen.getByText('查看')).toBeInTheDocument();
});

test('shows recovered retry hint while keeping the final status normal', () => {
  render(
    <TraceTable
      traces={[{ ...trace, retryRecovered: true }]}
      onViewDetail={() => {}}
      loading={false}
    />,
  );

  expect(screen.getByText('正常')).toBeInTheDocument();
  expect(screen.getByLabelText('已重试恢复')).toBeInTheDocument();
});
