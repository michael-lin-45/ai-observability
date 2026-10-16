import { test } from 'node:test';
import assert from 'node:assert/strict';
import { isBusinessScopeRead } from './fixtures/business_scope_read.mjs';

test('only the exact no-business-payload trace health probe is outside revocation query observation', () => {
  assert.equal(isBusinessScopeRead('/api/v1/traces/health'), false);
  for (const path of ['/api/v1/traces', '/api/v1/traces/trace-1', '/api/v1/traces/health/detail',
    '/api/v1/metrics/query', '/api/v1/metrics/query/batch', '/api/v1/sessions', '/api/v1/sessions/id',
    '/api/v1/logs', '/api/v1/ai/insights/v2/overview', '/api/v1/ai/insights/v2/tabs/diagnosis']) {
    assert.equal(isBusinessScopeRead(path), true, path);
  }
  assert.equal(isBusinessScopeRead('/api/v1/auth/me'), false);
});
