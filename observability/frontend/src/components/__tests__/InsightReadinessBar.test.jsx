import React from 'react';
import { render, screen } from '@testing-library/react';
import { beforeEach, expect, test, vi } from 'vitest';

/** ReadinessBar 的职责是「拿到快照后怎么呈现」，故直接替换消费 hook，聚焦呈现纪律 */
const hook = vi.hoisted(() => ({ value: null }));
vi.mock('../../context/InsightSnapshotContext', async (importOriginal) => {
  const actual = await importOriginal();
  return { ...actual, useInsightSnapshot: () => hook.value };
});

import InsightReadinessBar, { formatObservedAge } from '../InsightReadinessBar';

const readiness = (over = {}, snapOver = {}) => ({
  loading: false,
  error: null,
  notices: [],
  coverage: new Array(96).fill({}),
  catalogVersion: '2026-09-14.8',
  ruleVersion: 'aiins-rules-2026-09-17.2',
  snapshotId: 'snap-2026-09-14.8-rules-1-24h-1',
  refresh: () => {},
  dataReadiness: {
    coverageNumerator: 96,
    coverageDenominator: 96,
    withValue: 44,
    stale: 42,
    fresh: 0,
    waiting: 52,
    ruleCount: 34,
    ruleDefined: 0,
    latestMetricAgeSeconds: 44963,
    generatorVersion: 'aiins-snapshot-2026-09-19.1',
    ...over,
  },
  ...snapOver,
});

beforeEach(() => {
  hook.value = readiness();
});

test('LOADING 期间只报"加载中"，不显示会被误读成"来源全挂"的数字（I-16）', () => {
  hook.value = readiness({}, { loading: true, dataReadiness: null, coverage: [] });

  render(<InsightReadinessBar />);

  expect(screen.getByTestId('insight-readiness')).toHaveAttribute('data-loading', '1');
  expect(screen.getByText(/统一快照加载中/)).toBeInTheDocument();
  // 关键负向断言：加载中不得出现任何"已完成"数字
  expect(screen.queryByTestId('readiness-coverage')).not.toBeInTheDocument();
  expect(screen.queryByText('96 / 96')).not.toBeInTheDocument();
});

test('全部过期时显式给出"仅历史参考"，且不出现健康/正常字样（I-29 + §4.2）', () => {
  render(<InsightReadinessBar />);

  const notice = screen.getByTestId('readiness-stale-notice');
  expect(notice).toHaveTextContent('已过期');
  expect(notice).toHaveTextContent('历史参考');
  expect(notice).toHaveTextContent('不生成当前告警或健康结论');
  // 不得把 STALE 渲染成健康结论
  expect(notice).not.toHaveTextContent('健康：');
  expect(screen.getByTestId('readiness-age').textContent).toContain('12.5 小时前');
});

test('有可判定项时不再显示"仅历史参考"提示', () => {
  hook.value = readiness({ withValue: 2, fresh: 2, stale: 0, ruleDefined: 3 });

  render(<InsightReadinessBar />);

  expect(screen.queryByTestId('readiness-stale-notice')).not.toBeInTheDocument();
  expect(screen.getByTestId('readiness-with-value').textContent).toContain('新鲜 2');
});

test('★ fresh>0 但「可判 0 项」时仍须提示：日批/周批的 FRESH 不得掩盖"当前判不了"', () => {
  // 现场正是此形：44 项有值、42 STALE、2 FRESH（USG-016/017 为日批/周批 SLA）、ruleDefined=0。
  // 若判据写成 `fresh === 0`，本提示在最需要它的真实场景下**不会出现**（截图取证：摘要条无橙色提示）。
  hook.value = readiness({ withValue: 44, fresh: 2, stale: 42, ruleDefined: 0 });

  render(<InsightReadinessBar />);

  const notice = screen.getByTestId('readiness-stale-notice');
  expect(notice).toHaveTextContent('没有任何可形成当前结论的判定');
  expect(notice).toHaveTextContent('42');
  expect(notice).toHaveTextContent('2 项属日批/周批节奏');
});

test('窗口内没有任何受治理点时，不把 -1 秒渲染成"0 秒前"', () => {
  hook.value = readiness({ withValue: 0, stale: 0, fresh: 0, latestMetricAgeSeconds: -1 });

  render(<InsightReadinessBar />);

  expect(screen.getByTestId('readiness-age').textContent).toContain('窗口内无点');
  expect(screen.getByTestId('readiness-age').textContent).not.toContain('-1');
  expect(screen.queryByTestId('readiness-stale-notice')).not.toBeInTheDocument();
});

test('加载失败时说明"没拿到数"而非"确实没有数"', () => {
  hook.value = readiness({}, { error: '不支持的洞察时间窗：7d', dataReadiness: null });

  render(<InsightReadinessBar />);

  expect(screen.getByText(/不支持的洞察时间窗/)).toBeInTheDocument();
  expect(screen.getByText(/没拿到数/)).toBeInTheDocument();
});

test('adapter 透传的 notices 必须展示，不能被吞掉', () => {
  hook.value = readiness({}, { notices: ['覆盖不完整：90/96（禁止用成功请求数冒充目录覆盖率）'] });

  render(<InsightReadinessBar />);

  expect(screen.getByTestId('readiness-notices').textContent).toContain('覆盖不完整');
});

test('★ 脚注必须含生成器版本：版本不可见 ⇒ 结论不可复现（I-73）', () => {
  render(<InsightReadinessBar />);

  expect(screen.getByTestId('readiness-generator-version').textContent).toContain(
    'aiins-snapshot-2026-09-19.1'
  );

  // 后端没给时显式 '-'，不得回退成目录/规则版本冒充
  hook.value = readiness({ generatorVersion: undefined });
  render(<InsightReadinessBar />);
  const cell = screen.getAllByTestId('readiness-generator-version')[1];
  expect(cell.textContent).toBe('生成器 -');
});

test('formatObservedAge 不把未知年龄算成 0 秒', () => {
  expect(formatObservedAge(-1)).toBeNull();
  expect(formatObservedAge(null)).toBeNull();
  expect(formatObservedAge(undefined)).toBeNull();
  expect(formatObservedAge(45)).toBe('45 秒前');
  expect(formatObservedAge(600)).toBe('10 分钟前');
  expect(formatObservedAge(44963)).toBe('12.5 小时前');
  expect(formatObservedAge(172800)).toBe('2.0 天前');
});
