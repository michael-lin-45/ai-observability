import React from 'react';
import { render, screen } from '@testing-library/react';
import { describe, expect, test, vi } from 'vitest';
import MetricCard from '../MetricCard';

// 曲线本体换成桩：本文件只钉「加载态」分支，不关心 canvas。
vi.mock('../charts/MiniSpark', () => ({
  default: ({ data }) => <div data-testid="mini-spark-stub" data-points={(data || []).length} />,
}));

/**
 * 加载态与空态必须给出**不同的东西**（0915 总览大屏空态误导修复）。
 *
 * 旧行为：batch 未返回 ⇒ value=null ⇒ 卡片渲染 28px 灰色「暂无数据」，
 * 用户读到「系统没数据」，实际是「请求还在飞」。
 */
describe('MetricCard 加载态', () => {
  test('★ loading + empty ⇒ 渲染骨架，且完全不出现「暂无数据」', () => {
    render(
      <MetricCard
        label="智能体提问次数"
        value="-"
        empty
        loading
        emptyText="暂无数据"
        sourceStatus="LOADING"
        sparkData={[1, 2]}
      />,
    );

    expect(screen.getByTestId('metric-card-skeleton')).toBeInTheDocument();
    // 这是本次修复的核心断言：加载期间一个字都不能说成「暂无数据」
    expect(screen.queryByText('暂无数据')).toBeNull();
    // 骨架自带可读文案
    expect(screen.getByText('加载中…')).toBeInTheDocument();
  });

  test('★ loading 期间不渲染数据源徽章（否则徽章会抢跑成空态口径）', () => {
    const { container } = render(
      <MetricCard label="A" value="-" empty loading sourceStatus="LOADING" sparkData={[1]} />,
    );

    expect(container.querySelector('[data-source-status]')).toBeNull();
    expect(screen.getByTestId('metric-card-skeleton')).toBeInTheDocument();
  });

  test('★ loading 期间不渲染曲线与变化标注（没有数就没有形）', () => {
    render(
      <MetricCard
        label="A" value="-" empty loading sourceStatus="LOADING"
        sparkData={[1, 2, 3]} delta="↑ 1.0%" deltaUp
      />,
    );

    expect(screen.queryByTestId('card-spark-block')).toBeNull();
    expect(screen.queryByTestId('card-spark')).toBeNull();
    expect(screen.queryByTestId('mini-spark-stub')).toBeNull();
    expect(screen.queryByTestId('card-delta')).toBeNull();
    expect(screen.queryByTestId('card-delta-row')).toBeNull();
  });

  test('★ 加载结束后的真空态仍显示「暂无数据」与徽章（修复不得吃掉真空态）', () => {
    const { container } = render(
      <MetricCard
        label="A" value="-" empty emptyText="暂无数据"
        sourceStatus="NO_DATA" sparkData={[1]}
      />,
    );

    // 徽章 + 大号数值两处都写「暂无数据」，故用 AllBy
    expect(screen.getAllByText('暂无数据').length).toBeGreaterThan(0);
    expect(screen.queryByTestId('metric-card-skeleton')).toBeNull();
    expect(container.querySelector('[data-source-status="NO_DATA"]')).not.toBeNull();
  });

  test('加载结束、有真实值时正常渲染数值与曲线', () => {
    render(<MetricCard label="A" value="3543.3" unit="ms" sparkData={[10, 20]} />);

    expect(screen.getByText('3543.3')).toBeInTheDocument();
    expect(screen.queryByTestId('metric-card-skeleton')).toBeNull();
    expect(screen.getByTestId('mini-spark-stub').dataset.points).toBe('2');
  });

  test('不传 loading 时行为与修复前一致（向后兼容）', () => {
    render(<MetricCard label="A" value="-" empty emptyText="暂无数据" sparkData={[1]} />);

    expect(screen.getByText('暂无数据')).toBeInTheDocument();
    expect(screen.queryByTestId('metric-card-skeleton')).toBeNull();
  });
});
