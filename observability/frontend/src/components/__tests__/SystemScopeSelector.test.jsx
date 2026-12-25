import React from 'react';
import { fireEvent, render, screen } from '@testing-library/react';
import { beforeEach, expect, test, vi } from 'vitest';

/**
 * 顶栏多系统范围选择器组件行为测试（87 P2 §4.1，兼容 L8 §N.10.1 单元2）。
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
    selectedSystemKeys: [],
    readableSystemKeys: ['mbank-demo', 'crm'],
    rollupSystemKeys: null,
    generation: 1,
    selectAll: vi.fn(),
    resetToAll: vi.fn(),
    selectSystem: vi.fn(),
    selectSubset: vi.fn(),
    refreshScope: vi.fn(),
    ...over,
  };
  return scopeState.value;
}

beforeEach(() => {
  scopeState.value = null;
});

test('all 模式：默认展示"全部授权系统 · N 个"，可下拉改选单个系统', () => {
  const scope = setScope();
  render(<SystemScopeSelector />);

  const trigger = screen.getByTestId('system-scope-select');
  expect(trigger).toHaveTextContent('全部授权系统 · 2 个');
  fireEvent.click(trigger);

  // 取消 mbank-demo，仅保留 crm，点击确定
  fireEvent.click(screen.getByTestId('scope-checkbox-mbank-demo'));
  fireEvent.click(screen.getByTestId('scope-confirm-btn'));
  expect(scope.selectSystem).toHaveBeenCalledWith('crm');
});

test('single 模式：显示选中系统，可切回全部授权系统（动态汇总）', () => {
  const scope = setScope({ mode: 'single', selectedSystemKey: 'crm', selectedSystemKeys: ['crm'] });
  render(<SystemScopeSelector />);

  const trigger = screen.getByTestId('system-scope-select');
  expect(trigger).toHaveTextContent('crm');
  fireEvent.click(trigger);
  fireEvent.click(screen.getByTestId('scope-option-all'));
  expect(scope.selectAll).toHaveBeenCalledTimes(1);
});

test('loading 模式：禁用并提示"系统范围尚未就绪"', () => {
  setScope({ mode: 'loading', readableSystemKeys: [] });
  render(<SystemScopeSelector />);

  const trigger = screen.getByTestId('system-scope-select');
  expect(trigger).toHaveTextContent('系统范围尚未就绪');
  expect(trigger).toBeDisabled();
});

test('none 模式：禁用并提示"尚未获系统授权"', () => {
  setScope({ mode: 'none', readableSystemKeys: [] });
  render(<SystemScopeSelector />);

  const trigger = screen.getByTestId('system-scope-select');
  expect(trigger).toHaveTextContent('尚未获系统授权');
  expect(trigger).toBeDisabled();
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
  const trigger = screen.getByTestId('system-scope-select');
  expect(trigger).not.toBeDisabled();
  fireEvent.click(trigger);
  fireEvent.click(screen.getByTestId('scope-checkbox-crm'));
  fireEvent.click(screen.getByTestId('scope-confirm-btn'));
  expect(scope.selectSystem).toHaveBeenCalledWith('crm');
});

test('B03：非汇总系统在下拉中标注"不计入默认汇总"且仍可显式选中，展示名实时同步', () => {
  const scope = setScope({
    readableSystemKeys: ['credit-mall-lc', 'jiuwenclaw', 'mbank-demo'],
    rollupSystemKeys: ['jiuwenclaw', 'mbank-demo'],
    systemDisplays: {
      'credit-mall-lc': '积分商城-LangGraph',
      jiuwenclaw: 'WorkSwarm助手',
      'mbank-demo': '手机银行-Spring AI',
    },
  });
  const view = render(<SystemScopeSelector />);

  fireEvent.click(screen.getByTestId('system-scope-select'));
  expect(screen.getByText('WorkSwarm助手')).toBeInTheDocument();
  expect(screen.getByText('手机银行-Spring AI')).toBeInTheDocument();
  expect(screen.getByText('积分商城-LangGraph')).toBeInTheDocument();
  expect(screen.getByTestId('scope-non-rollup-credit-mall-lc')).toHaveTextContent('不计入默认汇总');

  // 非汇总系统仍可勾选并提交
  fireEvent.click(screen.getByTestId('scope-checkbox-credit-mall-lc'));
  fireEvent.click(screen.getByTestId('scope-confirm-btn'));
  expect(scope.selectSubset).toHaveBeenCalledWith(['jiuwenclaw', 'mbank-demo', 'credit-mall-lc']);

  // 更新展示名后重新打开验证同步
  setScope({
    readableSystemKeys: ['credit-mall-lc', 'jiuwenclaw', 'mbank-demo'],
    rollupSystemKeys: ['credit-mall-lc', 'jiuwenclaw', 'mbank-demo'],
    systemDisplays: {
      'credit-mall-lc': '积分商城-LangGraph',
      jiuwenclaw: 'WorkSwarm助手',
      'mbank-demo': '手机银行-SpringAI新版',
    },
    generation: 2,
  });
  view.rerender(<SystemScopeSelector />);
  fireEvent.click(screen.getByTestId('system-scope-select'));
  expect(screen.getByText('手机银行-SpringAI新版')).toBeInTheDocument();
  expect(screen.queryByTestId('scope-non-rollup-credit-mall-lc')).toBeNull();
});
