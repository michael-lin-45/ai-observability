import React from 'react';
import { phrase } from '../i18n/phrases';
import './skeleton.css';

/**
 * 懒加载路由的兜底骨架（0915「空态误导」修复）
 *
 * 旧实现是 `<div role="status">页面加载中…</div>` —— 无样式裸文本。
 * 首屏时用户看到的是「一大片空白 + 一行小黑字」，观感近乎白屏，
 * 与「页面坏了」无法区分。现在换成与内容区同宽的卡片骨架，
 * 明确表达「正在加载」而不是「没有内容」。
 *
 * 文案不再作为可见正文渲染，只保留为可访问名称（aria-label），
 * 由读屏播报；视觉上由灰条承担。
 */
const CARD_COUNT = 6;

function PageSkeleton({ label = phrase('页面加载中…') }) {
  return (
    <div
      data-testid="page-skeleton"
      role="status"
      aria-live="polite"
      aria-label={label}
      style={{ padding: '4px 0' }}
    >
      {/* 页面标题/筛选条占位 */}
      <div
        className="obs-skeleton-bar"
        data-testid="skeleton-bar"
        style={{ width: 160, height: 18, borderRadius: 4, marginBottom: 18 }}
      />
      <div
        style={{
          display: 'grid',
          gridTemplateColumns: 'repeat(auto-fit, minmax(min(100%, 260px), 1fr))',
          gap: 16,
        }}
      >
        {Array.from({ length: CARD_COUNT }).map((_, index) => (
          // 索引即身份：骨架是纯占位，没有业务 key 可用
          // eslint-disable-next-line react/no-array-index-key
          <div
            key={index}
            style={{
              background: '#fff',
              borderRadius: 8,
              padding: 20,
              boxShadow: '0 1px 2px rgba(0,0,0,.03)',
            }}
          >
            <div
              className="obs-skeleton-bar"
              data-testid="skeleton-bar"
              style={{ width: '55%', height: 13, borderRadius: 4, marginBottom: 14 }}
            />
            <div
              className="obs-skeleton-bar"
              data-testid="skeleton-bar"
              style={{ width: '38%', height: 26, borderRadius: 5 }}
            />
          </div>
        ))}
      </div>
    </div>
  );
}

export default PageSkeleton;
