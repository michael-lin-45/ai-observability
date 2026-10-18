import React from 'react';
import { render, screen } from '@testing-library/react';
import { expect, test } from 'vitest';
import SessionTable from '../SessionTable';

test.each([
  ['cancelled', '已取消'],
  ['unknown', '未知'],
  ['future-state', '未知'],
  [null, '未知'],
  ['completed', '正常'],
  ['active', '正常'],
  ['error', '异常'],
  ['waiting_user', '等待用户补充'],
  ['slow', '偏慢'],
])('session status %s is rendered as %s without inventing completion', (status, label) => {
  render(<SessionTable sessions={[{
    sessionId: 'native-status', systemKey: 'native-jiuwen', producer: 'native-source', status,
  }]} onViewSession={() => {}} />);
  expect(screen.getByRole('row', { name: /native-status/ })).toHaveTextContent(label);
  if (!['completed', 'active'].includes(status)) {
    expect(screen.queryByText('正常', { exact: true })).not.toBeInTheDocument();
  }
});
