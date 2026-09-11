import React from 'react';
import { render, screen } from '@testing-library/react';
import DataSourceStatusBadge from '../DataSourceStatusBadge';

test.each([
  ['WAITING_SOURCE', '等待外部数据源'],
  ['WAITING_EXTERNAL', '需外部系统'],
  ['NOT_IMPLEMENTED', '待实现'],
  ['DEMO_FIXTURE', '演示数据'],
])('%s renders an explicit non-numeric state', (status, label) => {
  render(<DataSourceStatusBadge status={status} value={94.2} suffix="%" />);

  expect(screen.getByText(label)).toBeInTheDocument();
  expect(screen.getByText(status)).toBeInTheDocument();
  expect(screen.queryByText(/94\.2/)).not.toBeInTheDocument();
});

test('fresh data may render the governed numeric value', () => {
  render(<DataSourceStatusBadge status="FRESH" value={94.2} suffix="%" />);

  expect(screen.getByText('94.2%')).toBeInTheDocument();
  expect(screen.getByText('实时')).toBeInTheDocument();
});
