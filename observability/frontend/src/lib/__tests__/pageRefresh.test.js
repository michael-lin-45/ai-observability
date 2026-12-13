import { describe, expect, test } from 'vitest';
import { refreshIntervalForPath } from '../pageRefresh';

describe('refreshIntervalForPath', () => {
  test('maps live list and dashboard pages to 30s', () => {
    expect(refreshIntervalForPath('/dashboard')).toBe(30_000);
    expect(refreshIntervalForPath('/session')).toBe(30_000);
    expect(refreshIntervalForPath('/trace')).toBe(30_000);
    expect(refreshIntervalForPath('/logs')).toBe(30_000);
    expect(refreshIntervalForPath('/alerts')).toBe(30_000);
  });

  test('maps heavy aggregation pages appropriately and disables auto-refresh on /insight', () => {
    expect(refreshIntervalForPath('/insight')).toBe(0);
    expect(refreshIntervalForPath('/catalog')).toBe(60_000);
  });

  test('does not auto-refresh configuration pages', () => {
    expect(refreshIntervalForPath('/settings')).toBe(0);
    expect(refreshIntervalForPath('/display-config')).toBe(0);
    expect(refreshIntervalForPath('/unknown')).toBe(0);
  });
});
