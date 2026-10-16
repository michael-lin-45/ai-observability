import fs from 'node:fs';
import { execFileSync } from 'node:child_process';
import { test, expect, absoluteAppUrl } from './auth.setup.mjs';

test('OJ-SESSION-05: original UI turns cause real context-engine compaction and reliable version references survive Replay', async ({ browser, page, request }) => {
  test.setTimeout(240000);
  const context = await browser.newContext(), native = await context.newPage();
  const finals = [], compression = [];
  native.on('websocket', socket => socket.on('framereceived', frame => {
    try {
      const event = JSON.parse(String(frame.payload));
      if (event.event === 'chat.final') finals.push(event.payload);
      if (String(event.event).includes('compress') || String(event.payload?.event_type).includes('compress')) compression.push(event);
    } catch { }
  }));
  try {
    await native.goto(process.env.JIUWEN_NATIVE_UI_URL, { waitUntil:'domcontentloaded' });
    const input = native.getByTestId('chat-input');
    await expect(input).toBeVisible({timeout:45000});
    for(let round=0;round<3;round++) {
      // The real forked compressor has a 2000-token minimum target. Keep that
      // production guard intact and provide enough ordinary historical input.
      await input.fill(`LOCAL46_CONTEXT_ROUND_${round}. Read-only conversation, no tools or transactions. ` + (round<2 ? 'Ordinary historical context for actual engine compression. '.repeat(300) : 'Respond after the real compacted context.'));
      await input.press('Enter');
      await expect.poll(()=>finals.length,{timeout:90000}).toBe(round+1);
      await expect(native.getByTestId('chat-input')).toBeEditable({timeout:10000});
    }
    const sid = finals[0].session_id;
    expect(finals.every(item=>item.session_id===sid)).toBe(true);
    const snapshot = () => JSON.parse(execFileSync(process.env.JIUWEN_NATIVE_PYTHON,
      ['test/observability/fixtures/prepare_native_reconciliation.py','--snapshot',sid], {encoding:'utf8'})).events;
    await expect.poll(()=>snapshot().filter(e=>e.body.event_type==='TURN_COMPLETED' && e.status==='SENT').length,{timeout:45000}).toBe(3);
    const events=snapshot();
    // Save actual events before assertions. A real-engine failure must remain evidence.
    fs.writeFileSync(test.info().outputPath('native-compaction-source.json'),JSON.stringify({sid,events,compression,actualOriginalUi:true,callbackInjection:false},null,2));
    const chain=events.map(e=>e.body).filter(e=>['CONTEXT_COMMITTED','CONTEXT_COMPACTED'].includes(e.event_type));
    const compactIndex=chain.findIndex(e=>e.event_type==='CONTEXT_COMPACTED');
    expect(compactIndex,'actual SDK engine completed callback required, not a manually emitted event').toBeGreaterThan(0);
    expect(chain[compactIndex].safe_projection.caused_by_event_id).toBe(chain[compactIndex-1].event_id);
    expect(chain[compactIndex].safe_projection.context_version).toBe(chain[compactIndex-1].safe_projection.context_version);
    const next=chain.slice(compactIndex+1).find(e=>e.event_type==='CONTEXT_COMMITTED');
    expect(next).toBeTruthy();
    expect(next.safe_projection.context_version).not.toBe(chain[compactIndex-1].safe_projection.context_version);
    expect(next.safe_projection.caused_by_event_id).toBe(chain[compactIndex].event_id);
    const identity=new URLSearchParams({systemKey:'native-jiuwen',producer:'native-jiuwen-e2e'});
    const response=await request.get(`/api/v1/sessions/${sid}?${identity}`);
    expect(response.status()).toBe(200); const session=(await response.json()).data;
    const projected=session.contextChain;
    for(const e of chain) expect(projected.find(p=>p.eventId===e.event_id)).toMatchObject({
      eventType:e.event_type,contextVersion:e.safe_projection.context_version,
      ...(e.safe_projection.caused_by_event_id ? {causedByEventId:e.safe_projection.caused_by_event_id} : {}),
    });
    await page.goto(absoluteAppUrl(`/session?sessionId=${sid}&${identity}`),{waitUntil:'domcontentloaded'});
    const replay=page.getByRole('dialog',{name:'会话回放',exact:true});
    await expect(replay).toContainText('CONTEXT_COMPACTED');
    await expect(replay).toContainText(chain[compactIndex].safe_projection.context_version);
    await expect(replay).toContainText(chain[compactIndex].safe_projection.caused_by_event_id);
    fs.writeFileSync(test.info().outputPath('native-compaction-platform.json'),JSON.stringify({sid,session,versionMeaning:'cv1 physical request content fingerprint, not upstream trajectory-v2 window ID',bankReceipt:false},null,2));
    await native.screenshot({path:test.info().outputPath('original-compaction-rounds.png'),fullPage:true});
    await page.screenshot({path:test.info().outputPath('platform-context-chain.png'),fullPage:true});
  } finally { await context.close(); }
});
