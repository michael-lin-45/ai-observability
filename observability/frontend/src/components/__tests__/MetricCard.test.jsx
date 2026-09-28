import React from 'react';
import { render, screen } from '@testing-library/react';
import { describe, expect, test, vi } from 'vitest';
import MetricCard from '../MetricCard';

// jsdom 没有 canvas 上下文（setup 里 getContext 返回 null），曲线本体换成桩，
// 本文件只钉「变化标注」的锚点位置与语义色。
vi.mock('../charts/MiniSpark', () => ({
  default: ({ data }) => <div data-testid="mini-spark-stub" data-points={(data || []).length} />,
}));

const BASE = { label: '首个可见内容', value: '3543.3', unit: 'ms', sparkData: [10, 20, 30] };

const RED = /#ff4d4f|255,\s*77,\s*79/;
const GREEN = /#52c41a|82,\s*196,\s*26/;
const GREY = /rgba?\(0,\s*0,\s*0/;

describe('MetricCard 变化标注', () => {
  // 主人口径：「应该是距离曲线图的右侧顶部固定多少距离」。
  // 因此 delta 锚在**曲线区块**的右上角（绝对定位），而不是挂在主数值那一行 ——
  // 挂数值行时，主数值下方的 0~2 行副指标会把 delta 往远离曲线的方向顶。
  test('标注锚在曲线区块右上角（absolute top:0 right:0）', () => {
    render(<MetricCard {...BASE} delta="↑ 46.2%" deltaUp deltaNote="所选时间内" />);

    const delta = screen.getByTestId('card-delta');
    const block = screen.getByTestId('card-spark-block');

    expect(delta.style.position).toBe('absolute');
    // 数值 0 会被规范化成 '0px'
    expect(delta.style.top).toBe('0px');
    expect(delta.style.right).toBe('0px');
    expect(block.style.position).toBe('relative');
    expect(delta.parentElement).toBe(block);
  });

  test('标注不在主数值那一行（否则会被副指标顶离曲线）', () => {
    render(<MetricCard {...BASE} delta="↑ 46.2%" deltaUp deltaNote="所选时间内" />);

    const valueRow = screen.getByText('3543.3').parentElement;
    const delta = screen.getByTestId('card-delta');

    expect(valueRow.contains(delta)).toBe(false);
    expect(valueRow).not.toBe(screen.getByTestId('card-spark-block'));
  });

  test('★ 副指标有 1~2 行时，标注仍留在曲线区块内、与曲线的固定距离不变', () => {
    const subLines = ['· 输入 11463Token', '· 输出 455Token'];
    render(
      <MetricCard {...BASE} primaryLabel="首个可见内容" subLines={subLines} delta="↑ 46.2%" deltaUp />,
    );

    const delta = screen.getByTestId('card-delta');
    const block = screen.getByTestId('card-spark-block');
    const subLinesBox = screen.getByText(subLines[0]).parentElement;

    // 标注在曲线区块内；副指标容器不是它的祖先 ⇒ 副指标行数无法把它推远
    expect(block.contains(delta)).toBe(true);
    expect(subLinesBox.contains(delta)).toBe(false);
    // 曲线顶部相对区块顶部的偏移是常量（标注行高预留带）
    expect(screen.getByTestId('card-spark').style.marginTop).toBe('15px');
  });

  test('曲线仍占满整行宽度，不被标注挤占', () => {
    render(<MetricCard {...BASE} delta="↑ 46.2%" deltaUp />);

    const spark = screen.getByTestId('card-spark');
    const block = screen.getByTestId('card-spark-block');
    const delta = screen.getByTestId('card-delta');

    expect(delta.parentElement).toBe(block);
    expect(spark.parentElement).toBe(block);
    expect(block.parentElement.style.flexDirection).toBe('column');
    expect(spark.style.width).toBe('');
    expect(spark.style.flex).toBe('');
    expect(spark.style.height).toBe('32px');
    expect(screen.getByTestId('mini-spark-stub').dataset.points).toBe('3');
  });

  test('无标注时不给曲线留预留带', () => {
    render(<MetricCard {...BASE} />);
    expect(screen.getByTestId('card-spark').style.marginTop).toBe('0px');
    expect(screen.queryByTestId('card-delta')).toBeNull();
  });

  test('质量徽标只显示正数计数且绑定为可读状态', () => {
    const { rerender } = render(<MetricCard {...BASE} metricId="RUN-004" clockSkewRejectionCount={12} />);
    expect(screen.getByTestId('metric-clock-skew-rejections')).toHaveTextContent('因时钟偏移剔除 12 条');

    rerender(<MetricCard {...BASE} metricId="RUN-004" clockSkewRejectionCount={0} />);
    expect(screen.queryByTestId('metric-clock-skew-rejections')).toBeNull();

    rerender(<MetricCard {...BASE} metricId="RUN-005" clockSkewRejectionCount={null} />);
    expect(screen.queryByTestId('metric-clock-skew-rejections')).toBeNull();
  });

  test('变化口径说明只进 tooltip，不在卡片正面再写一遍', () => {
    render(<MetricCard {...BASE} delta="↑ 46.2%" deltaUp deltaNote="所选时间内" />);

    expect(screen.getByTestId('card-delta').getAttribute('title')).toBe('所选时间内');
    expect(screen.getByTestId('card-delta').textContent).toBe('↑ 46.2%');
    expect(screen.queryByText('所选时间内')).toBeNull();
  });

  test('语义色：变差红、变好绿、仅观察灰', () => {
    const deltaOf = (deltaUp) => {
      const view = render(<MetricCard {...BASE} delta="↑ 46.2%" deltaUp={deltaUp} />);
      const color = screen.getByTestId('card-delta').style.color;
      view.unmount();
      return color;
    };

    expect(deltaOf(true)).toMatch(RED);
    expect(deltaOf(false)).toMatch(GREEN);
    expect(deltaOf(null)).toMatch(GREY);
  });

  test('没有曲线数据时标注退化为右对齐小字行', () => {
    render(<MetricCard label="兜底拒答触发率" value="20" unit="%" delta="↑ 1.0%" deltaUp sparkData={[]} />);

    const delta = screen.getByTestId('card-delta');
    expect(delta.textContent).toBe('↑ 1.0%');
    expect(delta.style.position).toBe('');
    expect(screen.getByTestId('card-delta-row').style.justifyContent).toBe('flex-end');
    expect(screen.queryByTestId('card-spark')).toBeNull();
    expect(screen.queryByTestId('card-spark-block')).toBeNull();
    expect(screen.queryByTestId('mini-spark-stub')).toBeNull();
  });

  test('空值卡不渲染曲线，标注退化为右对齐小字行', () => {
    render(
      <MetricCard label="待数据指标" value="-" empty emptyText="暂无数据" sparkData={[1, 2]} delta="↑ 1.0%" deltaUp />,
    );

    expect(screen.getByText('暂无数据')).toBeTruthy();
    expect(screen.getByTestId('card-delta-row')).toBeTruthy();
    expect(screen.queryByTestId('card-spark-block')).toBeNull();
    expect(screen.queryByTestId('mini-spark-stub')).toBeNull();
  });
});
