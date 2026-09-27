import { clampListPage, compactQuery, resolveListPage } from '../listQuery';

describe('resolveListPage', () => {
  test('keeps non-negative integers', () => {
    expect(resolveListPage(0)).toBe(0);
    expect(resolveListPage(3)).toBe(3);
  });

  test('click event and other junk become page 0', () => {
    expect(resolveListPage({ nativeEvent: {} })).toBe(0);
    expect(resolveListPage('1')).toBe(0);
    expect(resolveListPage(-1)).toBe(0);
    expect(resolveListPage(undefined)).toBe(0);
  });
});

describe('compactQuery', () => {
  test('drops empty strings and objects', () => {
    expect(compactQuery({
      traceId: 'abc',
      sessionId: '',
      page: { nativeEvent: true },
      size: 10,
    })).toEqual({ traceId: 'abc', size: 10 });
  });
});
