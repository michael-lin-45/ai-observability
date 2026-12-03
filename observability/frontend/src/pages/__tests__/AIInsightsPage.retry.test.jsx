import React, { useEffect, useState } from 'react';
import { fireEvent, render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { expect, test, vi } from 'vitest';
import AIInsightsPage from '../AIInsightsPage';

const scenario = vi.hoisted(() => ({ diagnosisLoad: vi.fn(), accuracyFails: true }));

vi.mock('../../context/InsightSnapshotContext', () => ({
  InsightSnapshotProvider: ({ children }) => children,
  useInsightSnapshot: () => ({}),
}));

vi.mock('../../components/DiagnosisUnified', () => ({
  default: function Diagnosis() {
    const [filter, setFilter] = useState('');
    useEffect(() => { scenario.diagnosisLoad(); }, []);
    return <input aria-label="诊断筛选" value={filter} onChange={event => setFilter(event.target.value)} />;
  },
}));

vi.mock('../AccuracyTab', () => ({
  default: function Accuracy() {
    if (scenario.accuracyFails) throw new Error('Accuracy failed to render');
    return <p>准确率已恢复</p>;
  },
}));

test('recovering a failed tab preserves the mounted state of a previously visited tab', async () => {
  const renderError = vi.spyOn(console, 'error').mockImplementation(() => {});
  try {
    render(<MemoryRouter future={{ v7_startTransition: true, v7_relativeSplatPath: true }}><AIInsightsPage /></MemoryRouter>);
    const filter = await screen.findByRole('textbox', { name: '诊断筛选' });
    fireEvent.change(filter, { target: { value: 'agent-a' } });
    expect(scenario.diagnosisLoad).toHaveBeenCalledTimes(1);

    fireEvent.click(screen.getByRole('tab', { name: '准确率分析' }));
    const retry = await screen.findByRole('button', { name: /重\s*试/ });
    scenario.accuracyFails = false;
    fireEvent.click(retry);
    expect(await screen.findByText('准确率已恢复')).toBeVisible();

    fireEvent.click(screen.getByRole('tab', { name: '智能诊断' }));
    expect(await screen.findByRole('textbox', { name: '诊断筛选' })).toHaveValue('agent-a');
    expect(scenario.diagnosisLoad).toHaveBeenCalledTimes(1);
  } finally {
    renderError.mockRestore();
  }
});
