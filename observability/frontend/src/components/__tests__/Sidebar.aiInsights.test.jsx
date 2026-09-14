import React from 'react';
import { beforeEach, expect, test, vi } from 'vitest';
import { render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { AppProvider } from '../../context/AppContext';
import { setObsAiInsightsEnabled } from '../../lib/obsSettings';
import Sidebar from '../Sidebar';

const mocks = vi.hoisted(() => ({ fetchSettings: vi.fn() }));

vi.mock('../../api/client', async (importOriginal) => {
  const actual = await importOriginal();
  return { ...actual, fetchSettings: mocks.fetchSettings };
});

beforeEach(() => {
  setObsAiInsightsEnabled(true);
  mocks.fetchSettings.mockReset();
});

function renderSidebar() {
  return render(
    <MemoryRouter>
      <AppProvider>
        <Sidebar />
      </AppProvider>
    </MemoryRouter>,
  );
}

test('AI 洞察开启时侧边栏保留「AI 洞察」菜单项（现状）', async () => {
  mocks.fetchSettings.mockResolvedValue({ aiInsightsEnabled: true });

  renderSidebar();

  expect(await screen.findByText('AI 洞察')).toBeInTheDocument();
});

test('AI 洞察关闭时侧边栏不渲染「AI 洞察」菜单项，其它项不受影响', async () => {
  mocks.fetchSettings.mockResolvedValue({ aiInsightsEnabled: false });

  renderSidebar();

  await waitFor(() => {
    expect(screen.queryByText('AI 洞察')).toBeNull();
  });
  expect(screen.getByText('总览大屏')).toBeInTheDocument();
  expect(screen.getByText('链路追踪')).toBeInTheDocument();
  expect(screen.getByText('系统设置')).toBeInTheDocument();
});
