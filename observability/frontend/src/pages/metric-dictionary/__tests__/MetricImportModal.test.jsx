import React from 'react';
import { fireEvent, render, screen } from '@testing-library/react';
import { expect, test, vi } from 'vitest';
import MetricImportModal from '../MetricImportModal';

test('does not allow committing an import preview with errors', () => {
  render(<MetricImportModal
    open
    preview={{ jobId: 'job-1', added: 1, changed: 2, removed: 0, errors: [{ message: '重复 ID' }], warnings: [] }}
    onValidate={vi.fn()}
    onCommit={vi.fn()}
    onCancel={() => {}}
  />);
  expect(screen.getByRole('button', { name: '提交到草稿' })).toBeDisabled();
  fireEvent.click(screen.getByRole('button', { name: '关闭导入' }));
});

test('shows full snapshot clear and delete confirmation details', () => {
  const onCommit = vi.fn();
  render(<MetricImportModal
    open
    preview={{
      jobId: 'job-2', diff: { added: 0, changed: 1, removed: 1 }, errors: [], warnings: [],
      fullSnapshot: true, exportScope: 'FULL', clearedTotal: 2,
      cleared: [{ metricId: 'RUN-001', field: 'definition', before: 'old definition' }],
      removedTotal: 1,
    }}
    onValidate={vi.fn()}
    onCommit={onCommit}
    onCancel={() => {}}
  />);

  expect(screen.getByText(/将清空 2 个字段/)).toBeInTheDocument();
  expect(screen.getByText(/将删除 1 个指标/)).toBeInTheDocument();
  const commit = screen.getByRole('button', { name: '确认清空/删除并提交' });
  expect(commit).toBeEnabled();
  fireEvent.click(commit);
  expect(onCommit).toHaveBeenCalledWith('job-2');
});
