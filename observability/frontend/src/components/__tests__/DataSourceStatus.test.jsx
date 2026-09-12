import React from 'react';
import { render, screen } from '@testing-library/react';
import DataSourceStatusBadge from '../DataSourceStatusBadge';

test.each([
  ['WAITING_SOURCE', '等待外部数据源'],
  ['WAITING_EXTERNAL', '需外部系统'],
  ['NOT_IMPLEMENTED', '待实现'],
  ['DEMO_FIXTURE', '演示数据'],
])('%s renders an explicit non-numeric state', (status, label) => {
  const { container } = render(<DataSourceStatusBadge status={status} value={94.2} suffix="%" />);

  expect(screen.getByText(label)).toBeInTheDocument();
  // 徽章只露中文口径：英文枚举码不得出现在可见文本里，但仍保留机器可读属性
  expect(screen.queryByText(status)).not.toBeInTheDocument();
  expect(container.querySelector(`[data-source-status="${status}"]`)).not.toBeNull();
  expect(screen.queryByText(/94\.2/)).not.toBeInTheDocument();
});

test('fresh data may render the governed numeric value', () => {
  render(<DataSourceStatusBadge status="FRESH" value={94.2} suffix="%" />);

  expect(screen.getByText('94.2%')).toBeInTheDocument();
  expect(screen.getByText('实时')).toBeInTheDocument();
  expect(screen.queryByText('FRESH')).not.toBeInTheDocument();
});

test('renders the English enumeration code only when explicitly requested', () => {
  const { container } = render(<DataSourceStatusBadge status="UNAVAILABLE" showCode />);

  expect(screen.getByText('数据不可用')).toBeInTheDocument();
  expect(screen.getByText('UNAVAILABLE')).toBeInTheDocument();
  expect(container.querySelector('[data-source-status="UNAVAILABLE"]')).not.toBeNull();
});
