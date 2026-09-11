import React from 'react';
import { render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { expect, test, vi } from 'vitest';
import { AppProvider } from '../../context/AppContext';
import Sidebar from '../Sidebar';

vi.mock('../../api/client', () => ({
  fetchSettings: vi.fn().mockResolvedValue({}),
}));

test('metric dictionary follows display configuration in the admin menu', () => {
  render(
    <MemoryRouter>
      <AppProvider>
        <Sidebar />
      </AppProvider>
    </MemoryRouter>,
  );

  const displayConfig = screen.getByText('指标展示配置');
  const dictionary = screen.getByText('指标字典');
  const settings = screen.getByText('系统设置');
  expect(displayConfig.compareDocumentPosition(dictionary) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  expect(dictionary.compareDocumentPosition(settings) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
});
