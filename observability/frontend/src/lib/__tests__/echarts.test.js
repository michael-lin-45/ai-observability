import { afterEach, describe, expect, it } from 'vitest';
import echarts from '../echarts';

const liveCharts = [];

afterEach(() => {
  liveCharts.splice(0).forEach((chart) => chart.dispose());
});

const cartesianOption = (type, data) => ({
  tooltip: {},
  grid: {},
  xAxis: { type: 'category', data: ['A', 'B'] },
  yAxis: { type: 'value' },
  series: [{ type, data }],
});

describe.each([
  ['line', cartesianOption('line', [1, 2])],
  ['bar', cartesianOption('bar', [1, 2])],
  ['scatter', cartesianOption('scatter', [[0, 1], [1, 2]])],
  ['boxplot', cartesianOption('boxplot', [[1, 2, 3, 4, 5]])],
  ['heatmap', {
    tooltip: {},
    grid: {},
    xAxis: { type: 'category', data: ['A'] },
    yAxis: { type: 'category', data: ['B'] },
    visualMap: { min: 0, max: 10 },
    series: [{ type: 'heatmap', data: [[0, 0, 5]] }],
  }],
  ['pie', { tooltip: {}, legend: {}, series: [{ type: 'pie', data: [{ name: 'A', value: 1 }] }] }],
  ['funnel', { tooltip: {}, legend: {}, series: [{ type: 'funnel', data: [{ name: 'A', value: 1 }] }] }],
])('%s chart registration', (type, option) => {
  it('accepts the real option through the modular registry', () => {
    const container = document.createElement('div');
    document.body.appendChild(container);
    const chart = echarts.init(container, null, {
      renderer: 'svg',
      width: 400,
      height: 300,
    });
    liveCharts.push(chart);

    chart.setOption(option);

    expect(chart.getOption().series[0].type).toBe(type);
    container.remove();
  });
});
