import React from 'react';
import { fireEvent, render, screen } from '@testing-library/react';
import { expect, test, vi } from 'vitest';
import MetricPublishModal from '../MetricPublishModal';

test('requires a change summary before publishing', () => {
  const onPublish = vi.fn();
  render(<MetricPublishModal open revision={7} validation={{ errors: [], warnings: [] }} onPublish={onPublish} onCancel={() => {}} />);
  expect(screen.getByRole('button', { name: '确认发布' })).toBeDisabled();
  fireEvent.change(screen.getByLabelText('变更摘要'), { target: { value: '更新 RUN-024 公式' } });
  fireEvent.click(screen.getByRole('button', { name: '确认发布' }));
  expect(onPublish).toHaveBeenCalledWith(7, '更新 RUN-024 公式');
});

test('shows baseline drift without blocking a ready technical publish', () => {
  const onPublish = vi.fn();
  render(<MetricPublishModal
    open
    revision={7}
    validation={{ errors: [], warnings: [] }}
    releaseCheck={{
      status: 'READY', changes: [], message: '可发布',
      baselineContentStatus: 'DB_AHEAD', baselineTechnicalStatus: 'MATCH', baselineDriftCount: 0,
    }}
    onPublish={onPublish}
    onCancel={() => {}}
  />);

  expect(screen.getByText(/YAML 基线内容存在漂移/)).toBeInTheDocument();
  fireEvent.change(screen.getByLabelText('变更摘要'), { target: { value: '展示字段更新' } });
  expect(screen.getByRole('button', { name: '确认发布' })).toBeEnabled();
});
