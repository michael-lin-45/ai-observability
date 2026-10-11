import { execFileSync } from 'node:child_process';
import fs from 'node:fs';
import { test, expect } from './auth.setup.mjs';
import { parseH2List } from './fixtures/h2_fact_reader.mjs';

// Opt-in restored-history compatibility only. Not a Spring AI business or Jiuwen acceptance ID.
test.skip(process.env.OBS_RESTORED_HISTORY_CHECK !== 'true', 'Requires explicitly selected restored shared database.');
test('restored Spring AI history: authenticated list/detail keep composite attribution and existing turns', async ({ request }) => {
  const jar = process.env.JIUWEN_NATIVE_H2_JAR;
  const url = process.env.SPRING_DATASOURCE_URL;
  expect(jar).toBeTruthy(); expect(url).toBeTruthy();
  const sql = "SELECT s.session_id,s.system_key,s.producer,s.status,COUNT(t.id) AS expected_turn_count FROM sessions s JOIN session_turns t ON t.system_key=s.system_key AND t.producer=s.producer AND t.session_id=s.session_id WHERE s.start_time<TIMESTAMP '2026-09-24 00:00:00' AND s.system_key='mbank-demo' AND s.producer='mobile-ai-bank-agent' GROUP BY s.id,s.session_id,s.system_key,s.producer,s.status HAVING COUNT(t.id) BETWEEN 1 AND 10 ORDER BY s.id LIMIT 1";
  const rows = parseH2List(execFileSync('java', ['-cp', jar, 'org.h2.tools.Shell', '-url', url, '-user', 'sa', '-sql', sql, '-list'],
    { encoding: 'utf8', maxBuffer: 1024 * 1024 }), { requireEventId: false });
  expect(rows, 'restored historical sample must actually exist; no synthetic replacement').toHaveLength(1);
  const row = rows[0];
  const scope = new URLSearchParams({ systemKey: row.system_key, producer: row.producer });
  const detailResponse = await request.get(`/api/v1/sessions/${encodeURIComponent(row.session_id)}?${scope}`);
  expect(detailResponse.status()).toBe(200);
  const detailBody = await detailResponse.json();
  expect(detailBody.code).toBe(0);
  const detail = detailBody.data;
  expect(detail.sessionId).toBe(row.session_id);
  expect(detail.systemKey).toBe(row.system_key);
  expect(detail.producer).toBe(row.producer);
  expect(detail.status).toBe(row.status);
  expect(detail.turns).toHaveLength(Number(row.expected_turn_count));
  const listParams = new URLSearchParams({ systemKey: row.system_key, sessionId: row.session_id, size: '100',
    from: '2026-01-01T00:00:00Z', to: '2026-09-24T00:00:00Z' });
  const listResponse = await request.get(`/api/v1/sessions?${listParams}`);
  expect(listResponse.status()).toBe(200);
  const listBody = await listResponse.json();
  expect(listBody.code).toBe(0);
  expect(listBody.data.applied_systems).toEqual([row.system_key]);
  expect(listBody.data.content.some(s => s.sessionId === row.session_id && s.systemKey === row.system_key && s.producer === row.producer)).toBe(true);
  // Do not persist original historical dialogue, user IDs or credentials.
  fs.writeFileSync(test.info().outputPath('restored-history-compat-summary.json'), JSON.stringify({
    listHttp: listResponse.status(), detailHttp: detailResponse.status(), systemKey: row.system_key,
    producer: row.producer, statusPreserved: true, sourceTurnCount: Number(row.expected_turn_count),
    apiTurnCount: detail.turns.length, historicalBusinessReplayed: false,
  }, null, 2));
});
