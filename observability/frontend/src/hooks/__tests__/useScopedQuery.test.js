import React from 'react';
import { renderHook } from '@testing-library/react';
import { beforeEach, describe, expect, test, vi } from 'vitest';

const scopeState = vi.hoisted(() => ({ value: null }));
vi.mock('../../context/SystemScopeContext', async (importOriginal) => ({
  ...await importOriginal(),
  useSystemScope: () => scopeState.value,
}));

import {
  fetchWithScopeValidation,
  scopeMatchesExpected,
  useScopedQuery,
} from '../useScopedQuery';

/**
 * L8 共享范围查询接线（设计 72 §N.10.1 状态规则 2/3/5）：
 * - all 省略 systemKey、single 显式 key、其余 mode 停查询；
 * - expected applied systems 校验：不符刷新一次 me 仍不符拒呈现（OBS_SCOPE_MISMATCH）；
 * - legacy 兜底（无 Provider 的隔离测试）不参与范围校验。
 */
const scopeFor = (over = {}) => ({
  mode: 'all',
  selectedSystemKey: null,
  readableSystemKeys: ['mbank-demo', 'crm'],
  generation: 3,
  isLegacy: false,
  selectSystem: vi.fn(),
  refreshScope: vi.fn(),
  ...over,
});

beforeEach(() => {
  scopeState.value = scopeFor();
});

describe('scopeMatchesExpected', () => {
  test('集合相等即匹配（顺序无关）', () => {
    expect(scopeMatchesExpected(['crm', 'mbank-demo'], ['mbank-demo', 'crm'])).toBe(true);
    expect(scopeMatchesExpected(['crm'], ['crm'])).toBe(true);
  });

  test('数量/内容不一致或畸形输入一律不匹配', () => {
    expect(scopeMatchesExpected(['mbank-demo'], ['mbank-demo', 'crm'])).toBe(false);
    expect(scopeMatchesExpected(['mbank-demo'], ['crm'])).toBe(false);
    expect(scopeMatchesExpected(null, ['crm'])).toBe(false);
    expect(scopeMatchesExpected(['crm'], undefined)).toBe(false);
  });
});

describe('useScopedQuery', () => {
  test('同范围的新Context对象不重建查询依赖，避免取消未完成的卡片查询', () => {
    const snapshotRef = { current: { mode: 'all', generation: 3 } };
    scopeState.value = scopeFor({ snapshotRef });
    const { result, rerender } = renderHook(() => useScopedQuery());
    const previous = result.current;
    scopeState.value = { ...scopeState.value, readableSystemKeys: [...scopeState.value.readableSystemKeys] };
    rerender();
    expect(result.current.expectedSystems).toBe(previous.expectedSystems);
    expect(result.current.isCurrent).toBe(previous.isCurrent);
    expect(previous.isCurrent(3)).toBe(true);
    snapshotRef.current = { mode: 'none', generation: 4 };
    expect(previous.isCurrent(3)).toBe(false);
  });

  test('真实授权集合变化更新期望集合，旧代校验立即失效', () => {
    const snapshotRef = { current: { mode: 'all', generation: 3 } };
    scopeState.value = scopeFor({ snapshotRef });
    const { result, rerender } = renderHook(() => useScopedQuery());
    const previous = result.current;
    snapshotRef.current = { mode: 'all', generation: 4 };
    scopeState.value = { ...scopeState.value, readableSystemKeys: ['crm'], generation: 4 };
    rerender();
    expect(result.current.expectedSystems).toEqual(['crm']);
    expect(previous.isCurrent(3)).toBe(false);
    expect(result.current.isCurrent(4)).toBe(true);
  });

  test('single：显式 key，期望集合为 [key]', () => {
    scopeState.value = scopeFor({ mode: 'single', selectedSystemKey: 'crm' });
    const { result } = renderHook(() => useScopedQuery());
    expect(result.current).toMatchObject({
      systemKey: 'crm',
      ready: true,
      scopeGeneration: 3,
      validateScope: true,
    });
    expect(result.current.expectedSystems).toEqual(['crm']);
  });

  test('all：省略 key，期望集合为 me 授权全集（≠全库）', () => {
    const { result } = renderHook(() => useScopedQuery());
    expect(result.current.systemKey).toBeUndefined();
    expect(result.current.ready).toBe(true);
    expect(result.current.expectedSystems).toEqual(['mbank-demo', 'crm']);
  });

  test('loading/none/selection-required：ready=false 且不带 key、期望集合为空', () => {
    for (const mode of ['loading', 'none', 'selection-required']) {
      scopeState.value = scopeFor({
        mode,
        selectedSystemKey: mode === 'selection-required' ? 'crm' : null,
      });
      const { result } = renderHook(() => useScopedQuery());
      expect(result.current.ready, mode).toBe(false);
      expect(result.current.systemKey, mode).toBeUndefined();
      expect(result.current.expectedSystems, mode).toEqual([]);
    }
  });

  test('legacy 兜底不参与范围校验', () => {
    scopeState.value = scopeFor({ isLegacy: true, readableSystemKeys: [] });
    const { result } = renderHook(() => useScopedQuery());
    expect(result.current.ready).toBe(true);
    expect(result.current.validateScope).toBe(false);
  });
});

describe('fetchWithScopeValidation', () => {
  test('拒呈现错误带独立的客户端校验编号，不冒充服务端request id', async () => {
    const fail = () => fetchWithScopeValidation(async () => ({ meta: { applied_systems: ['other'] } }), {
      expectedSystems: ['crm'],
    }).catch((error) => error);
    const first = await fail();
    const second = await fail();
    expect(first.clientQueryId).toMatch(/^scope-[a-zA-Z0-9-]+$/);
    expect(first.message).toContain(first.clientQueryId);
    expect(first.requestId).toBeUndefined();
    expect(second.clientQueryId).not.toBe(first.clientQueryId);
  });
  test('刷新me使旧代请求过期时不重试或返回旧业务数据', async () => {
    let current = true;
    let calls = 0;
    const attempt = async () => { calls += 1; return { data: 'old', meta: { appliedSystems: ['other'] } }; };
    await expect(fetchWithScopeValidation(attempt, {
      expectedSystems: ['crm'], isCurrent: () => current,
      refreshScope: async () => { current = false; },
    })).rejects.toMatchObject({ name: 'AbortError' });
    expect(calls).toBe(1);
  });
  test('范围一致：直接返回，不刷新 me', async () => {
    const attempt = vi.fn(async () => ({ data: { v: 1 }, meta: { applied_systems: ['crm'] } }));
    const refreshScope = vi.fn();
    const result = await fetchWithScopeValidation(attempt, { expectedSystems: ['crm'], refreshScope });
    expect(result.data).toEqual({ v: 1 });
    expect(attempt).toHaveBeenCalledTimes(1);
    expect(refreshScope).not.toHaveBeenCalled();
  });

  test('范围不符：刷新一次后重试，仍不符抛 OBS_SCOPE_MISMATCH（拒呈现）', async () => {
    const attempt = vi.fn(async () => ({ data: { v: 1 }, meta: { applied_systems: ['ghost'] } }));
    const refreshScope = vi.fn();
    await expect(fetchWithScopeValidation(attempt, { expectedSystems: ['crm'], refreshScope }))
      .rejects.toMatchObject({ code: 'OBS_SCOPE_MISMATCH', expectedSystems: ['crm'], appliedSystems: ['ghost'] });
    expect(attempt).toHaveBeenCalledTimes(2);
    expect(refreshScope).toHaveBeenCalledTimes(1);
  });

  test('范围不符但重试后一致：返回第二次结果', async () => {
    let call = 0;
    const attempt = vi.fn(async () => {
      call += 1;
      return call === 1
        ? { data: { v: 1 }, meta: { applied_systems: ['ghost'] } }
        : { data: { v: 2 }, meta: { applied_systems: ['crm'] } };
    });
    const refreshScope = vi.fn();
    const result = await fetchWithScopeValidation(attempt, { expectedSystems: ['crm'], refreshScope });
    expect(result.data).toEqual({ v: 2 });
    expect(refreshScope).toHaveBeenCalledTimes(1);
  });

  test('validate=false（legacy）：不校验不重试，原样返回', async () => {
    const attempt = vi.fn(async () => ({ v: 1 }));
    const result = await fetchWithScopeValidation(attempt, {
      expectedSystems: [],
      refreshScope: vi.fn(),
      validate: false,
    });
    expect(result).toEqual({ v: 1 });
    expect(attempt).toHaveBeenCalledTimes(1);
  });
});
