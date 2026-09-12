import React from 'react';
import { render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { expect, test, vi } from 'vitest';
import { AppProvider } from '../../context/AppContext';
import Sidebar from '../Sidebar';

vi.mock('../../api/client', () => ({
  fetchSettings: vi.fn().mockResolvedValue({}),
}));

test('sidebar footer keeps LIVE status and drops demo version text', () => {
  render(
    <MemoryRouter>
      <AppProvider>
        <Sidebar />
      </AppProvider>
    </MemoryRouter>,
  );

  expect(screen.getByText('LIVE')).toBeInTheDocument();
  expect(screen.queryByText(/mobile-ai-demo/i)).not.toBeInTheDocument();
  expect(screen.queryByText(/v0\.1/)).not.toBeInTheDocument();
});
