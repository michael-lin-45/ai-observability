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

test('rollupSystemKeys 与 systemDisplays 变化时，下拉枚举值立即同步仅展示启用汇总的系统与最新展示名', () => {
  setScope({
    readableSystemKeys: ['credit-mall-lc', 'jiuwenclaw', 'mbank-demo', 'test.orders_api-87c7a6d4'],
    rollupSystemKeys: ['jiuwenclaw', 'mbank-demo'],
    systemDisplays: {
      'credit-mall-lc': '积分商城-LangGraph',
      jiuwenclaw: 'WorkSwarm助手',
      'mbank-demo': '手机银行-Spring AI',
    },
  });
  const view = render(<SystemScopeSelector />);

  fireEvent.mouseDown(screen.getByRole('combobox', { name: '系统范围' }));
  expect(screen.getByText('WorkSwarm助手')).toBeInTheDocument();
  expect(screen.getByText('手机银行-Spring AI')).toBeInTheDocument();
  expect(screen.queryByText('积分商城-LangGraph')).toBeNull();
  expect(screen.queryByText('test.orders_api-87c7a6d4')).toBeNull();

  // 修改授权系统配置后：开启 credit-mall-lc 并重命名 mbank-demo
  setScope({
    readableSystemKeys: ['credit-mall-lc', 'jiuwenclaw', 'mbank-demo', 'test.orders_api-87c7a6d4'],
    rollupSystemKeys: ['credit-mall-lc', 'jiuwenclaw', 'mbank-demo'],
    systemDisplays: {
      'credit-mall-lc': '积分商城-LangGraph',
      jiuwenclaw: 'WorkSwarm助手',
      'mbank-demo': '手机银行-SpringAI新版',
    },
  });
  view.rerender(<SystemScopeSelector />);

  expect(screen.getByText('积分商城-LangGraph')).toBeInTheDocument();
  expect(screen.getByText('手机银行-SpringAI新版')).toBeInTheDocument();
});
