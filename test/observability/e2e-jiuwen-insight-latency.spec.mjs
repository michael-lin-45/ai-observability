import fs from 'node:fs';
import { test, expect, postJson } from './auth.setup.mjs';

// Snapshot-cold is not JVM/DB/metric-cache cold. This bounded Demo diagnostic
// intentionally reports measurements without inventing a production SLO.
test('R12: scoped snapshot rebuild and cached overview latency, without reducing coverage', async ({ request }) => {
  test.setTimeout(240000);
  const base = '/api/v1/ai/insights/v2';
  const params = { systemKey: 'native-jiuwen', range: '24h' };
  const samples = [];
  const counters = async () => {
    const response = await request.get(`${base}/cache`, { params: { systemKey: params.systemKey } });
    expect(response.status()).toBe(200);
    const { data } = await response.json();
    return { scanCount: data.scanCount, hitCount: data.hitCount, mergedCount: data.mergedCount };
  };
  try {
    for (let round = 0; round < 3; round += 1) {
      const before = await counters();
      const started = performance.now();
      const response = await postJson(request, `${base}/refresh?${new URLSearchParams(params)}`, undefined,
        { timeout: 30000 });
      expect(response.status()).toBe(200);
      const payload = await response.json();
      const elapsedMs = Math.round(performance.now() - started);
      expect(payload.data?.refreshed).toBe(true);
      expect(payload.data.appliedSystems).toEqual([params.systemKey]);
      expect(payload.data.coverage).toHaveLength(96);
      const snapshot = payload.data;
      const after = await counters();
      expect(after.scanCount).toBe(before.scanCount + 1);
      samples.push({ round, kind: 'SNAPSHOT_REBUILD_METRIC_CACHE_UNCONTROLLED', elapsedMs,
        includesCsrfRequest: true, snapshotId: snapshot.snapshotId, window: snapshot.window,
        coverage: snapshot.coverage.length, before, after });
      for (let repeat = 0; repeat < 2; repeat += 1) {
        const warmStarted = performance.now();
        const warm = await request.get(`${base}/overview`, { params, timeout: 30000 });
        expect(warm.status()).toBe(200);
        const { data } = await warm.json();
        const warmElapsedMs = Math.round(performance.now() - warmStarted);
        expect(data.appliedSystems).toEqual([params.systemKey]);
        expect(data.coverage).toHaveLength(96);
        const sameWindow = JSON.stringify(data.window) === JSON.stringify(snapshot.window);
        const current = await counters();
        if (sameWindow) {
          expect(data.snapshotId).toBe(snapshot.snapshotId);
          expect(current.scanCount).toBe(after.scanCount);
        }
        samples.push({ round, repeat, kind: sameWindow ? 'CACHED_OVERVIEW' : 'WINDOW_ROLLOVER_NOT_HOT',
          elapsedMs: warmElapsedMs, snapshotId: data.snapshotId, window: data.window,
          coverage: data.coverage.length, counters: current });
      }
    }
  } finally {
    fs.writeFileSync(test.info().outputPath('insight-latency.json'), JSON.stringify({
      scope: params.systemKey, samples, performanceSlo: 'NOT_SIGNED', runtime: 'CURRENT_OWNED_STACK',
      concurrencyPrecondition: 'No other browser verification or snapshot construction during this run; scanCount is process-global, extra scans invalidate this diagnostic.',
      note: 'Snapshot invalidated via the existing authorized refresh endpoint; no business configuration or transaction changed.',
    }, null, 2));
  }
});
