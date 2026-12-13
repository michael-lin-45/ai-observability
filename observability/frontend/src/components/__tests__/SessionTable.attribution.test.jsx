import React from 'react';
import { fireEvent, render, screen } from '@testing-library/react';
import { expect, test, vi } from 'vitest';
import SessionTable from '../SessionTable';

/**
 * T5-D（设计 72 §N.10.1 归属与导航）：列表行保留 systemKey、会话保留 producer；
 * 跨系统行 systemKey 必须可辨，同系统多 producer 会话带 producer 徽标；
 * 旧行无身份显示占位，不渲染假身份。
 */

const baseRow = {
  userId: 'u1',
  channel: 'APP',
  time: '2026-10-04 10:00:00',
  duration: 1200,
  rounds: 2,
  agents: ['agent-x'],
  tokens: 10,
  status: 'completed',
};

test('跨系统行的 systemKey 可辨（归属列回显）', () => {
  render(
    <SessionTable
      sessions={[
        { ...baseRow, sessionId: 'sess-a', systemKey: 'crm', producer: 'producer-a' },
        { ...baseRow, sessionId: 'sess-b', systemKey: 'mbank-demo', producer: 'producer-b' },
      ]}
      onViewSession={() => {}}
    />,
  );

  expect(screen.getByText('crm')).toBeInTheDocument();
  expect(screen.getByText('mbank-demo')).toBeInTheDocument();
});

test('同系统多 producer 会话：归属列只显示第一个名称，producer 收进悬停提示', () => {
  render(
    <SessionTable
      sessions={[
        { ...baseRow, sessionId: 'sess-a', systemKey: 'crm', producer: 'producer-a' },
        { ...baseRow, sessionId: 'sess-c', systemKey: 'crm', producer: 'producer-c' },
      ]}
      onViewSession={() => {}}
    />,
  );

  // 2026-12-14 主人要求：归属只显示第一个名称（systemKey），producer 不再占列宽
  const cells = screen.getAllByTestId('session-attribution');
  expect(cells).toHaveLength(2);
  for (const cell of cells) {
    expect(cell.textContent).toBe('crm');
  }
  expect(cells[0].getAttribute('title')).toContain('producer-a');
  expect(cells[1].getAttribute('title')).toContain('producer-c');
});

test('长名称在归属列单行省略，完整信息在 title 中可查', () => {
  const systemKey = 'mobile-bank-jiuwen-java';
  const producer = 'mobile-bank-jiuwen-java-e2e';
  render(<SessionTable sessions={[{ ...baseRow, sessionId: 'long-attribution', systemKey, producer }]} onViewSession={() => {}} />);
  const attribution = screen.getByTestId('session-attribution');
  expect(attribution).toHaveStyle({ whiteSpace: 'nowrap', overflow: 'hidden', textOverflow: 'ellipsis' });
  expect(attribution.textContent).toBe(systemKey);
  expect(attribution.getAttribute('title')).toContain(systemKey);
  expect(attribution.getAttribute('title')).toContain(producer);
});

test('旧行无身份显示占位符，不渲染假身份', () => {
  render(
    <SessionTable
      sessions={[
        { ...baseRow, sessionId: 'sess-a', systemKey: 'crm', producer: 'producer-a' },
        { ...baseRow, sessionId: 'sess-old' },
      ]}
      onViewSession={() => {}}
    />,
  );

  const attributionCells = screen.getAllByTestId('session-attribution');
  expect(attributionCells).toHaveLength(2);
  expect(attributionCells[0].textContent).toContain('crm');
  expect(attributionCells[1].textContent).toBe('-');
});

test('点击查看把整行（含三元组）交给 onViewSession', () => {
  const onViewSession = vi.fn();
  render(
    <SessionTable
      sessions={[{ ...baseRow, sessionId: 'sess-a', systemKey: 'crm', producer: 'producer-a' }]}
      onViewSession={onViewSession}
    />,
  );

  fireEvent.click(screen.getByText('查看'));

  expect(onViewSession).toHaveBeenCalledWith(
    expect.objectContaining({ sessionId: 'sess-a', systemKey: 'crm', producer: 'producer-a' }),
  );
});

test('同sid三元组各行独立，重排删除不遗留行或重复key', () => {
  const error = vi.spyOn(console, 'error').mockImplementation(() => {});
  const onViewSession = vi.fn();
  const rows = [
    { ...baseRow, sessionId: 'shared', systemKey: 'A', producer: 'P' },
    { ...baseRow, sessionId: 'shared', systemKey: 'A', producer: 'Q' },
    { ...baseRow, sessionId: 'shared', systemKey: 'B', producer: 'R' },
  ];
  try {
    const { rerender } = render(<SessionTable sessions={rows} onViewSession={onViewSession} />);
    expect(error.mock.calls.flat().map(String).join(' ')).not.toContain('same key');
    rerender(<SessionTable sessions={[rows[2], rows[0]]} onViewSession={onViewSession} />);
    expect(screen.getAllByTestId('session-attribution')).toHaveLength(2);
    expect(screen.queryByText('Q')).not.toBeInTheDocument();
    fireEvent.click(screen.getAllByText('查看')[0]);
    expect(onViewSession).toHaveBeenLastCalledWith(rows[2]);
  } finally {
    error.mockRestore();
  }
});
