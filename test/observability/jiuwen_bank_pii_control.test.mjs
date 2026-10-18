import { test } from 'node:test';
import assert from 'node:assert/strict';
import { assertPiiControl, pii } from './jiuwen_bank_pii_control.mjs';
const safe = `姓名${pii.name} order=${pii.order} normal-label [REDACTED]`;
test('Safe name/order controls pass', () => assertPiiControl(safe));
for (const key of ['phone', 'identity', 'card', 'secret']) {
  test(`Raw ${key} is rejected`, () => assert.throws(() => assertPiiControl(safe + pii[key])));
}
for (const key of ['name', 'order']) {
  test(`Missing ${key} control is rejected`, () => assert.throws(() => assertPiiControl(safe.replace(pii[key], ''))));
}
