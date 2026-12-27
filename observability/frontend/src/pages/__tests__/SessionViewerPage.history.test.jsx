import React from 'react';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import client from '../../api/client';
import { SystemScopeContext } from '../../context/SystemScopeContext';
import SessionViewerPage from '../SessionViewerPage';

const selectedSystemKey = 'mobile-bank-spring-ai';
const scope = {
  mode: 'single', selectedSystemKey, readableSystemKeys: [selectedSystemKey], generation: 1,
  refreshScope: vi.fn(), isLegacy: false,
};
let get;

beforeEach(() => {
  window.history.replaceState(null, '', '/session');
  get = vi.spyOn(client, 'get').mockResolvedValue({
    data: { content: [], totalElements: 35 },
    meta: { applied_systems: [selectedSystemKey] },
  });
});

afterEach(() => vi.restoreAllMocks());

function page() {
  render(<SystemScopeContext.Provider value={scope}><SessionViewerPage /></SystemScopeContext.Provider>);
}

function selectRange(value) {
  fireEvent.change(screen.getByRole('combobox', { name: '时间范围' }), { target: { value } });
}

function date(label, value) {
  fireEvent.change(screen.getByLabelText(label), { target: { value } });
}

function search() {
  fireEvent.click(screen.getByRole('button', { name: '查询' }));
}

async function listCall(number, params) {
  await waitFor(() => expect(get).toHaveBeenCalledTimes(number));
  const [path, options] = get.mock.calls.at(-1);
  expect(path).toBe('/sessions');
  expect(options.params).toEqual({ page: 0, size: 10, systemKey: selectedSystemKey, ...params });
  expect(options.includeMeta).toBe(true);
  expect(options.signal).toBeInstanceOf(AbortSignal);
}

test('retained history and submitted filters retain the selected system and paginate applied criteria', async () => {
  page();
  await listCall(1);
  fireEvent.click(await screen.findByRole('button', { name: '下一页' }));
  await listCall(2, { page: 1 });

  fireEvent.change(screen.getByPlaceholderText('user.id'), { target: { value: 'retained-user' } });
  expect(get).toHaveBeenCalledTimes(2);
  search();
  await listCall(3, { userId: 'retained-user' });
  await waitFor(() => expect(screen.getByRole('button', { name: '上一页' })).toBeDisabled());

  // Editing the draft dates does not change an already submitted search when paging.
  selectRange('custom');
  date('起始日期', '2026-09-04');
  date('结束日期', '2026-09-04');
  fireEvent.click(await screen.findByRole('button', { name: '下一页' }));
  await listCall(4, { userId: 'retained-user', page: 1 });
  search();
  await listCall(5, {
    userId: 'retained-user', from: '2026-09-04T00:00:00+08:00', to: '2026-09-04T23:59:59.999999+08:00',
  });
});

test('invalid dates issue no search and a default precise ID sends no implicit date restriction', async () => {
  page();
  await listCall(1);
  selectRange('custom');
  search();
  expect(screen.getByRole('alert')).toHaveTextContent('请选择有效的起止日期');
  date('起始日期', '2026-09-05');
  date('结束日期', '2026-09-04');
  search();
  expect(screen.getByRole('alert')).toHaveTextContent('开始日期不得晚于结束日期');
  expect(get).toHaveBeenCalledTimes(1);

  fireEvent.change(screen.getByPlaceholderText('session.id'), { target: { value: 'retained-session' } });
  selectRange('');
  search();
  await listCall(2, { sessionId: 'retained-session' });

  selectRange('custom');
  date('起始日期', '2026-09-04');
  search();
  await listCall(3, { sessionId: 'retained-session',
    from: '2026-09-04T00:00:00+08:00', to: '2026-09-04T23:59:59.999999+08:00',
  });
});
