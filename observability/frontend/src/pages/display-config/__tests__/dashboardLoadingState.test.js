import { describe, expect, test } from 'vitest';
import { dashboardCardSourceStatus, evaluateCard } from '../evaluateDashboard';
import { getSourceStatusMeta } from '../../../utils/observabilityView';

/**
 * 「还没拿到数」≠「确实没有数」（0915 总览大屏空态误导修复）
 *
 * 现象：打开 /obs/dashboard 后，batch 还没返回的 ~400ms 里，24 张卡全部渲染成
 * 28px 灰色「暂无数据」。用户读到的结论是「系统没有数据」，实际是「请求还在飞」。
 *
 * 根因：dashboardCardSourceStatus 把 `value == null`（未加载）与「服务端明确无数据」
 * 合并成同一个 NO_DATA。
 */

const CARD = { primary: { expr: 'AGT-001' }, secondary: [] };

describe('★ 未加载不得冒充「无数据」', () => {
  test('loading 且样本为空 ⇒ LOADING，而不是 NO_DATA', () => {
    expect(dashboardCardSourceStatus(CARD, {}, null, null, { loading: true })).toBe('LOADING');
  });

  test('loading 结束后样本仍为空 ⇒ 回到 NO_DATA（真空态不能被吃掉）', () => {
    expect(dashboardCardSourceStatus(CARD, {}, null, null, { loading: false })).toBe('NO_DATA');
  });

  test('不传 options 时与旧实现完全一致（向后兼容）', () => {
    expect(dashboardCardSourceStatus(CARD, {}, null, null)).toBe('NO_DATA');
    expect(dashboardCardSourceStatus(CARD, {}, null, 'boom')).toBe('NO_DATA');
  });
});

describe('★ LOADING 判定必须窄，不得把刷新变成闪骨架', () => {
  test('已有样本（有限值）⇒ 即使正在刷新也保持原判定，不改判 LOADING', () => {
    const samples = { 'AGT-001': { value: 3, status: 'FRESH' } };
    expect(dashboardCardSourceStatus(CARD, samples, 3, null, { loading: true })).toBeNull();
  });

  test('已有样本但该样本本身是 STALE ⇒ 刷新期间仍标 STALE', () => {
    const samples = { 'AGT-001': { value: 3, status: 'STALE' } };
    expect(dashboardCardSourceStatus(CARD, samples, 3, null, { loading: true })).toBe('STALE');
  });

  test('样本已到但状态是等待类 ⇒ 保留业务语义，不改判 LOADING', () => {
    const samples = { 'AGT-001': { value: null, status: 'WAITING_SOURCE' } };
    expect(dashboardCardSourceStatus(CARD, samples, null, null, { loading: true })).toBe('WAITING_SOURCE');
  });

  test('首屏请求失败（样本仍为空）时卡片维持 LOADING；错误文案由页面级 error 条单独呈现', () => {
    // 不把「请求失败」也渲染成卡片级「暂无数据」，否则错误被静默成空态
    expect(dashboardCardSourceStatus(CARD, {}, null, 'batch failed', { loading: true })).toBe('LOADING');
    expect(dashboardCardSourceStatus(CARD, {}, null, 'batch failed', { loading: false })).toBe('NO_DATA');
  });

  test('evaluateCard 透传 loading', () => {
    expect(evaluateCard(CARD, {}, 3600, { loading: true }).status).toBe('LOADING');
    expect(evaluateCard(CARD, {}, 3600).status).toBe('NO_DATA');
  });
});

describe('状态字典：LOADING / EMPTY / NO_DATA 三者可区分', () => {
  test('LOADING 有独立条目，文案不是「暂无数据」', () => {
    const meta = getSourceStatusMeta('LOADING');
    expect(meta.status).toBe('LOADING');
    expect(meta.label).not.toBe('暂无数据');
    expect(meta.numeric).toBe(false);
  });

  test('★ EMPTY 与 NO_DATA 不再逐字段相同', () => {
    const e = getSourceStatusMeta('EMPTY');
    const n = getSourceStatusMeta('NO_DATA');
    const keys = ['label', 'tone', 'color', 'background', 'border'];
    expect(keys.some((k) => e[k] !== n[k])).toBe(true);
  });

  test('LOADING / EMPTY / NO_DATA 三者 label 互不相同', () => {
    const labels = ['LOADING', 'EMPTY', 'NO_DATA'].map((s) => getSourceStatusMeta(s).label);
    expect(new Set(labels).size).toBe(3);
  });
});
