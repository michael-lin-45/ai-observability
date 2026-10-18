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

test('同系统多 producer 会话各自显示 producer 徽标', () => {
  render(
    <SessionTable
      sessions={[
        { ...baseRow, sessionId: 'sess-a', systemKey: 'crm', producer: 'producer-a' },
        { ...baseRow, sessionId: 'sess-c', systemKey: 'crm', producer: 'producer-c' },
      ]}
      onViewSession={() => {}}
    />,
  );

  expect(screen.getByText('producer-a')).toBeInTheDocument();
  expect(screen.getByText('producer-c')).toBeInTheDocument();
});

test('长系统和producer在窄归属列内分行换行，不能把来源挤到裁剪区外', () => {
  const systemKey = 'mobile-bank-jiuwen-java';
  const producer = 'mobile-bank-jiuwen-java-e2e';
  render(<SessionTable sessions={[{ ...baseRow, sessionId: 'long-attribution', systemKey, producer }]} onViewSession={() => {}} />);
  const attribution = screen.getByTestId('session-attribution');
  expect(attribution).toHaveStyle({ flexDirection: 'column', maxWidth: '100%' });
  for (const text of [systemKey, producer]) {
    expect(screen.getByText(text)).toHaveStyle({ whiteSpace: 'normal', overflowWrap: 'anywhere', maxWidth: '100%' });
  }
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
