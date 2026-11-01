import React from 'react';
import { readFileSync } from 'node:fs';
import { createHash } from 'node:crypto';
import { join } from 'node:path';
import { render, screen } from '@testing-library/react';
import { describe, expect, test, vi } from 'vitest';

/**
 * RV24-13 — InsightReadinessBar 标签化四态 fixture（pending / error / none / auto）。
 *
 * 与既有 data-verdict 状态合同测试的分工：本文件把四种状态做成**落盘的标签化 fixture**
 * （fixtures/readiness-four-state/*.fixture.json），逐文件校验 SHA256 与 manifest 一致
 * （fixture 不得被静默改写），再按 fixture 的 expect 契约渲染断言：
 *   - error 后无 data（不渲染任何 Stat 数据格）；error 不得降级 none；
 *   - auto 只依据 ruleDefined>0，不依赖洞察卡片非空（topInsights=[] 仍 auto）；
 *   - pending 不出现任何定论数字（I-16）。
 */

const hook = vi.hoisted(() => ({ value: null }));
vi.mock('../../context/InsightSnapshotContext', async (importOriginal) => {
  const actual = await importOriginal();
  return { ...actual, useInsightSnapshot: () => hook.value };
});

import InsightReadinessBar from '../InsightReadinessBar';

const DIR = join(__dirname, 'fixtures', 'readiness-four-state');
const LABELS = ['pending', 'error', 'none', 'auto'];
const manifest = JSON.parse(readFileSync(join(DIR, 'manifest.json'), 'utf8'));

const loadFixture = (label) => JSON.parse(readFileSync(join(DIR, `${label}.fixture.json`), 'utf8'));

const renderFixture = (label) => {
  const fx = loadFixture(label);
  hook.value = { refresh: () => {}, ...fx.snapshot };
  const utils = render(<InsightReadinessBar />);
  return { fx, utils };
};

describe('RV24-13 四态 fixture：SHA 一致（防漂移）', () => {
  for (const label of LABELS) {
    test(`fixture[${label}] SHA256 与 manifest.json 记录一致`, () => {
      const raw = readFileSync(join(DIR, `${label}.fixture.json`));
      const sha = createHash('sha256').update(raw).digest('hex');
      expect(sha).toBe(manifest.fixtures[label]);
    });
  }
});

describe('RV24-13 四态 fixture：DOM 契约', () => {
  test('pending：verdict=pending、data-loading=1、无任何数据格', () => {
    const { fx } = renderFixture('pending');
    expect(fx.expect.verdict).toBe('pending');
    const box = screen.getByTestId('insight-readiness');
    expect(box).toHaveAttribute('data-verdict', 'pending');
    expect(box).toHaveAttribute('data-loading', '1');
    // 定论数字一律不出现（I-16）
    expect(screen.queryByTestId('readiness-coverage')).not.toBeInTheDocument();
    expect(screen.queryByTestId('readiness-with-value')).not.toBeInTheDocument();
    expect(screen.queryByTestId('readiness-rules')).not.toBeInTheDocument();
  });

  test('error：verdict=error，不得降级 none/auto；error 后无 data（数据格不渲染）', () => {
    const { fx } = renderFixture('error');
    expect(fx.expect.verdict).toBe('error');
    const box = screen.getByTestId('insight-readiness');
    expect(box).toHaveAttribute('data-verdict', 'error');
    for (const banned of fx.expect.notVerdict) {
      expect(box.getAttribute('data-verdict')).not.toBe(banned);
    }
    expect(screen.getByText(/没拿到数/)).toBeInTheDocument();
    expect(screen.queryByTestId('readiness-coverage')).not.toBeInTheDocument();
    expect(screen.queryByTestId('readiness-with-value')).not.toBeInTheDocument();
  });

  test('none：verdict=none，与 error 分明；数据格正常渲染', () => {
    const { fx } = renderFixture('none');
    expect(fx.expect.verdict).toBe('none');
    const box = screen.getByTestId('insight-readiness');
    expect(box).toHaveAttribute('data-verdict', 'none');
    for (const banned of fx.expect.notVerdict) {
      expect(box.getAttribute('data-verdict')).not.toBe(banned);
    }
    expect(screen.getByTestId('readiness-coverage')).toBeInTheDocument();
    expect(screen.getByTestId('readiness-with-value')).toBeInTheDocument();
  });

  test('auto：ruleDefined>0 即 auto；卡片空（topInsights=[]）不影响判定', () => {
    const { fx } = renderFixture('auto');
    expect(fx.expect.cardsEmpty).toBe(true);
    expect(fx.snapshot.topInsights).toEqual([]);
    const box = screen.getByTestId('insight-readiness');
    expect(box).toHaveAttribute('data-verdict', 'auto');
    for (const banned of fx.expect.notVerdict) {
      expect(box.getAttribute('data-verdict')).not.toBe(banned);
    }
    expect(screen.getByTestId('readiness-rules').textContent).toContain('3 项可判');
  });
});
