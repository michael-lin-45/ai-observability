import { randomUUID } from 'node:crypto';
import fs from 'node:fs';
import { test, expect } from './auth.setup.mjs';

// Real original Demo HTTP transport, not reliable business cancellation acceptance.
test('JAVA-CANCEL-ROUTE: original Demo rejects unknown task and invalid identity with SDK errors', async ({ request }) => {
  expect(process.env.JIUWEN_JAVA_URL, 'owned original Demo must be running').toBeTruthy();
  const checks = [];
  for (const [params, expected] of [[{ id: `missing-${randomUUID()}` }, -32001], [{}, -32602]]) {
    const response = await request.post(`${process.env.JIUWEN_JAVA_URL}/a2a`, {
      data: { jsonrpc: '2.0', id: 'original-cancel-check', method: 'CancelTask', params },
    });
    expect(response.status()).toBe(200);
    const body = await response.json();
    expect(body.id).toBe('original-cancel-check');
    expect(body.error?.code).toBe(expected);
    expect(body.result).toBeUndefined();
    checks.push({ expectedCode: expected, actualCode: body.error.code, resultPresent: false });
  }
  fs.writeFileSync(test.info().outputPath('java-cancel-route-original.json'), JSON.stringify({
    evidenceKind: 'original-java-http-negative-cancel-route', checks,
    reliableCancellationAccepted: false, productionAuthorizationAccepted: false,
  }, null, 2));
});
