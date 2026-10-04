import React from 'react';
import { fireEvent, render, screen } from '@testing-library/react';
import { beforeEach, expect, test, vi } from 'vitest';

/**
 * L8 顶栏系统范围选择器（§N.10.1 单元2）组件行为测试。
 * 直接 mock useSystemScope，钉住五种 mode 的呈现与 selectSystem 接线。
 */
const scopeState = vi.hoisted(() => ({ value: null }));
vi.mock('../../context/SystemScopeContext', () => ({
  useSystemScope: () => scopeState.value,
  ALL_AUTHORIZED: 'ALL_AUTHORIZED',
}));

import SystemScopeSelector from '../SystemScopeSelector';

function setScope(over = {}) {
  scopeState.value = {
    mode: 'all',
    selectedSystemKey: null,
    readableSystemKeys: ['mbank-demo', 'crm'],
    generation: 1,
    selectSystem: vi.fn(),
    refreshScope: vi.fn(),
    ...over,
  };
  return scopeState.value;
}

beforeEach(() => {
  scopeState.value = null;
});

test('all 模式：默认"全部授权系统"，可下拉改选具体系统', () => {
  const scope = setScope();
  render(<SystemScopeSelector />);

  expect(screen.getByText('全部授权系统')).toBeInTheDocument();
  fireEvent.mouseDown(screen.getByRole('combobox', { name: '系统范围' }));
  fireEvent.click(screen.getByText('crm'));
  expect(scope.selectSystem).toHaveBeenCalledWith('crm');
});

test('single 模式：显示选中系统，可切回全部授权系统', () => {
  const scope = setScope({ mode: 'single', selectedSystemKey: 'crm' });
  render(<SystemScopeSelector />);

  expect(screen.getByText('crm')).toBeInTheDocument();
  fireEvent.mouseDown(screen.getByRole('combobox', { name: '系统范围' }));
  fireEvent.click(screen.getByText('全部授权系统'));
  expect(scope.selectSystem).toHaveBeenCalledWith('ALL_AUTHORIZED');
});

test('loading 模式：禁用并提示"系统范围尚未就绪"', () => {
  setScope({ mode: 'loading', readableSystemKeys: [] });
  render(<SystemScopeSelector />);

  expect(screen.getByText('系统范围尚未就绪')).toBeInTheDocument();
  expect(document.querySelector('.ant-select-disabled')).not.toBeNull();
});

test('none 模式：禁用并提示"尚未获系统授权"', () => {
  setScope({ mode: 'none', readableSystemKeys: [] });
  render(<SystemScopeSelector />);

  expect(screen.getByText('尚未获系统授权')).toBeInTheDocument();
  expect(document.querySelector('.ant-select-disabled')).not.toBeNull();
});

test('selection-required 模式：警示授权变化但保持可改选，不自动扩为全集', () => {
  const scope = setScope({
    mode: 'selection-required',
    selectedSystemKey: 'mbank-demo',
    readableSystemKeys: ['crm'],
    generation: 2,
  });
  render(<SystemScopeSelector />);

  expect(screen.getByTestId('system-scope-warning'))
    .toHaveTextContent('系统授权已变化，请重新选择');
  expect(document.querySelector('.ant-select-disabled')).toBeNull();
  fireEvent.mouseDown(screen.getByRole('combobox', { name: '系统范围' }));
  fireEvent.click(screen.getByText('crm'));
  expect(scope.selectSystem).toHaveBeenCalledWith('crm');
});
