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
