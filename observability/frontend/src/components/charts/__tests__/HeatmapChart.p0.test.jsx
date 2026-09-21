import React from 'react';
import { render, screen } from '@testing-library/react';
import { beforeEach, expect, test, vi } from 'vitest';

/**
 * AIINS-P0-01 — 空混淆矩阵不得用 DEFAULT_MATRIX 兜底填充。
 *
 * 设计 39 §2.4 / §5.1：真实评测准确率（QLT-003/025/026）当前为 WAITING_EXTERNAL，
 * 无带标注样本 ⇒ 必须隐藏混淆矩阵、Cramér's V 与 Top-3 混淆对，改为展示
 * 「等待评测 / 无标注样本」说明。原实现 HeatmapChart.jsx:104
 *   `const sourceMatrix = hasData ? matrix : DEFAULT_MATRIX;`
 * 会在零样本时渲染一套硬编码 5×5 矩阵并算出 Cramér's V，比空白更误导。
 */

const chartSpy = vi.hoisted(() => ({ options: [] }));

vi.mock('../EChart', () => ({
  default: ({ option }) => {
    chartSpy.options.push(option);
    return <div data-testid="echart-stub" />;
  },
}));

// eslint-disable-next-line import/first
import HeatmapChart from '../HeatmapChart';

/** 从捕获的 option 中取热力图 series 的单元格数据（无图则视为 0 格） */
function heatCells() {
  const opt = chartSpy.options[0];
  const series = opt && Array.isArray(opt.series) ? opt.series : [];
  const heat = series.find((s) => s && s.type === 'heatmap');
  return heat && Array.isArray(heat.data) ? heat.data : [];
}

beforeEach(() => {
  chartSpy.options.length = 0;
});

test('AIINS-P0-01 空矩阵不渲染默认混淆矩阵/Cramér\'s V/Top-3，且明确提示等待评测', () => {
  render(<HeatmapChart xLabels={[]} yLabels={[]} matrix={[]} />);

  // 1) 不得出现默认矩阵的 5×5 = 25 个格子
  expect(heatCells()).toHaveLength(0);

  // 2) 不得出现 Cramér's V 摘要卡（精确匹配卡片标题；空态说明里正当提及该词，不算）
  expect(screen.queryByText("Cramér's V")).not.toBeInTheDocument();

  // 3) 不得出现 Top-3 混淆对（同上，精确匹配列表标题）
  expect(screen.queryByText('Top-3 混淆对')).not.toBeInTheDocument();

  // 4) 不得出现默认矩阵推导出的任何结论值（0.82 为旧 DEFAULT_MATRIX 的 Cramér's V）
  expect(screen.queryByText('0.82')).not.toBeInTheDocument();
  expect(screen.queryByText(/混淆严重|健康|关注/)).not.toBeInTheDocument();

  // 5) 必须给出诚实空态说明
  expect(screen.getByText(/等待评测|无标注样本/)).toBeInTheDocument();
});

test('AIINS-P0-01 空矩阵（显式 0 长度行）同样不兜底', () => {
  render(<HeatmapChart xLabels={['转账']} yLabels={['转账']} matrix={[[]]} />);

  expect(heatCells()).toHaveLength(0);
  expect(screen.queryByText("Cramér's V")).not.toBeInTheDocument();
  expect(screen.queryByText('Top-3 混淆对')).not.toBeInTheDocument();
  expect(screen.getByText(/等待评测|无标注样本/)).toBeInTheDocument();
});

test('AIINS-P0-01 有真实矩阵时照常渲染矩阵、Cramér\'s V 与 Top-3（防止过度修复）', () => {
  const matrix = [
    [9, 1],
    [2, 8],
  ];
  render(<HeatmapChart xLabels={['转账', '账单']} yLabels={['转账', '账单']} matrix={matrix} />);

  expect(heatCells()).toHaveLength(4);
  expect(screen.getByText(/Cramér/i)).toBeInTheDocument();
  expect(screen.getByText(/Top-3 混淆对/)).toBeInTheDocument();
  expect(screen.queryByText(/等待评测|无标注样本/)).not.toBeInTheDocument();
});
