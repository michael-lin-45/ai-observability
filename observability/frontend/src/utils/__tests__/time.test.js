import { describe, expect, test } from 'vitest';
import { formatCalendarDateTime } from '../time';

describe('formatCalendarDateTime', () => {
  test('epoch 毫秒格式化为北京时间年月日时分秒', () => {
    // 2026-09-07 12:18:03 CST = 2026-09-07 04:18:03 UTC
    expect(formatCalendarDateTime(Date.UTC(2026, 8, 7, 4, 18, 3))).toBe('2026-09-07 12:18:03');
  });

  test('不输出 epoch 数字', () => {
    const text = formatCalendarDateTime(1_757_221_083_000);
    expect(text).toMatch(/^\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}$/);
    expect(text).not.toMatch(/1[0-9]{12}/);
  });

  test('无效值返回 null', () => {
    expect(formatCalendarDateTime(null)).toBeNull();
    expect(formatCalendarDateTime('not-a-date')).toBeNull();
  });
});
