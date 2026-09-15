import React from 'react';
import { render, screen } from '@testing-library/react';
import { describe, expect, test } from 'vitest';
import PageSkeleton from '../PageSkeleton';

/**
 * 懒加载路由的 fallback（0915）。
 *
 * 旧行为：`<Suspense fallback={<div>页面加载中…</div>}>` —— 无样式裸文本，
 * 用户看到的是「一大片空白 + 一行小黑字」，观感近乎白屏。
 */
describe('PageSkeleton 懒加载兜底', () => {
  test('★ 渲染骨架而不是裸文本', () => {
    render(<PageSkeleton />);

    expect(screen.getByTestId('page-skeleton')).toBeInTheDocument();
    // 骨架灰条至少要有若干块，否则不构成「骨架」
    expect(screen.getAllByTestId('skeleton-bar').length).toBeGreaterThanOrEqual(4);
  });

  test('★ 不再把「页面加载中…」当可见正文渲染（旧实现的那行小黑字）', () => {
    render(<PageSkeleton />);
    // 文案仍在，但只作为无障碍读屏标签，不再是用户可见正文
    expect(screen.queryByText('页面加载中…')).toBeNull();
    expect(screen.getByTestId('page-skeleton').getAttribute('aria-label')).toBe('页面加载中…');
  });

  test('可访问性：role=status + aria-live，读屏会播报加载中', () => {
    render(<PageSkeleton />);

    const el = screen.getByTestId('page-skeleton');
    expect(el.getAttribute('role')).toBe('status');
    expect(el.getAttribute('aria-live')).toBe('polite');
  });
});
