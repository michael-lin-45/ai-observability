import test from 'node:test';
import assert from 'node:assert/strict';

let findTraceAcrossPages;
try {
  ({ findTraceAcrossPages } = await import('./fixtures/trace-page-search.mjs'));
} catch {
  findTraceAcrossPages = undefined;
}

function response(body, status = 200) {
  return { ok: () => status >= 200 && status < 300, json: async () => body };
}

test('finds a real matching trace on a later authorized page and loads its detail', async () => {
  assert.equal(typeof findTraceAcrossPages, 'function', 'trace page scanner is implemented');
  const requested = [];
  const request = {
    async get(value) {
      const url = new URL(value);
      requested.push(url);
      if (url.pathname.endsWith('/traces')) {
        const page = Number(url.searchParams.get('page'));
        return response({ data: {
          totalPages: 2,
          content: page === 0 ? [{ traceId: 'recent-trace' }] : [{ traceId: 'older-legacy-trace' }],
        } });
      }
      const traceId = decodeURIComponent(url.pathname.split('/').at(-1));
      const operationName = traceId === 'older-legacy-trace' ? 'L0-DomainRouter' : 'mobile-chat';
      return response({ data: { traceId, spanTree: [{ spanId: 'root', operationName, children: [] }] } });
    },
  };

  const found = await findTraceAcrossPages({
    request,
    api: 'http://obs.local/api/v1',
    systemKey: 'mbank-demo',
    size: 100,
    scanAllPages: true,
    predicate: (_detail, spans) => spans.some((span) => span.operationName === 'L0-DomainRouter'),
  });

  assert.equal(found.detail.traceId, 'older-legacy-trace');
  assert.equal(found.spans[0].operationName, 'L0-DomainRouter');
  const listRequests = requested.filter((url) => url.pathname.endsWith('/traces'));
  assert.deepEqual(listRequests.map((url) => url.searchParams.get('page')), ['0', '1']);
  assert.ok(requested.every((url) => url.searchParams.get('systemKey') === 'mbank-demo'));
});

test('keeps existing callers bounded to the first page unless full history is requested', async () => {
  assert.equal(typeof findTraceAcrossPages, 'function', 'trace page scanner is implemented');
  const listPages = [];
  const request = {
    async get(value) {
      const url = new URL(value);
      if (url.pathname.endsWith('/traces')) {
        listPages.push(Number(url.searchParams.get('page')));
        return response({ data: { totalPages: 3, content: [{ traceId: `trace-${url.searchParams.get('page')}` }] } });
      }
      return response({ data: { traceId: url.pathname.split('/').at(-1), spanTree: [{ spanId: 'root', operationName: 'unmatched' }] } });
    },
  };

  const found = await findTraceAcrossPages({
    request,
    api: 'http://obs.local/api/v1',
    size: 50,
    predicate: () => false,
  });

  assert.equal(found, null);
  assert.deepEqual(listPages, [0]);
});

test('uses a system-scoped exact traceId filter instead of scanning a large history', async () => {
  assert.equal(typeof findTraceAcrossPages, 'function', 'trace page scanner is implemented');
  const listUrls = [];
  const detailUrls = [];
  const request = {
    async get(value) {
      const url = new URL(value);
      if (url.pathname.endsWith('/traces')) {
        listUrls.push(url);
        return response({ data: { totalPages: 8266, content: [{ traceId: 'selected-real-trace' }] } });
      }
      detailUrls.push(url);
      return response({ data: { traceId: 'selected-real-trace', spanTree: [{ spanId: 'root', operationName: 'old-graph' }] } });
    },
  };
  const found = await findTraceAcrossPages({
    request,
    api: 'http://obs.local/api/v1',
    systemKey: 'mbank-demo',
    size: 50,
    scanAllPages: true,
    traceId: 'selected-real-trace',
    predicate: (_detail, spans) => spans.some((span) => span.operationName === 'old-graph'),
  });

  assert.equal(found.detail.traceId, 'selected-real-trace');
  assert.equal(listUrls.length, 1);
  assert.equal(listUrls[0].searchParams.get('traceId'), 'selected-real-trace');
  assert.equal(listUrls[0].searchParams.get('systemKey'), 'mbank-demo');
  assert.equal(detailUrls.length, 1);
  assert.equal(detailUrls[0].searchParams.get('systemKey'), 'mbank-demo');
});

test('refuses an unbounded detail scan when full-history volume is too large', async () => {
  const request = {
    async get(value) {
      const url = new URL(value);
      assert.equal(url.pathname.endsWith('/traces'), true);
      return response({ data: { totalElements: 413288, totalPages: 8266, content: [] } });
    },
  };
  await assert.rejects(
    () => findTraceAcrossPages({
      request,
      api: 'http://obs.local/api/v1',
      systemKey: 'mbank-demo',
      size: 50,
      scanAllPages: true,
      predicate: () => false,
    }),
    /requires a preselected traceId/,
  );
});
