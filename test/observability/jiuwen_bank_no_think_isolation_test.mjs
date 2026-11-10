// Negative control: an inherited absolute telemetry URL must receive no fixture POSTs.
import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import { spawn } from 'node:child_process';
import { resolve, join } from 'node:path';
import { mkdirSync, createWriteStream, writeFileSync, readFileSync } from 'node:fs';

const out=resolve(process.argv[2]);mkdirSync(out,{recursive:true});
let escaped=0;
const tap=createServer(async(req,res)=>{
  if(req.method==='POST')escaped++;
  for await(const chunk of req){} // Controlled loopback sink only, never a real platform.
  res.writeHead(202,{'Content-Type':'application/json'});res.end('{"code":0}');
});
try{
  await new Promise((done,reject)=>{tap.once('error',reject);tap.listen(0,'127.0.0.1',done);});
  const log=createWriteStream(join(out,'browser.log'));
  const child=spawn(process.execPath,['test/observability/jiuwen_bank_no_think_browser.mjs',join(out,'browser')],
    {cwd:process.cwd(),windowsHide:true,env:{...process.env,VITE_OBS_BASE:'http://127.0.0.1:'+tap.address().port},stdio:['ignore','pipe','pipe']});
  child.stdout.pipe(log);child.stderr.pipe(log);
  const exit=await new Promise((done,reject)=>{child.once('error',reject);child.once('exit',done);});log.end();
  writeFileSync(join(out,'isolation.json'),JSON.stringify({exit,escapedFixturePosts:escaped},null,2));
  assert.equal(exit,0,'Browser fixture process must pass');
  assert.equal(escaped,0,'Inherited absolute observability URL received fixture POSTs');
  const proof=JSON.parse(readFileSync(join(out,'browser/result.json'),'utf8'));
  assert.ok(proof.mockedPublicRequests>0,'Actual public requests must be intercepted');
  assert.equal(proof.foreignRequests.length,0,'No foreign browser requests allowed');
  assert.equal(proof.publicRawMarkerHits, 0, 'Public event payloads cannot carry the raw marker');
  assert.deepEqual(proof.legs.map(leg => leg.withSyntheticRaw), [false, true]);
  assert.ok(proof.legs.every(leg => leg.thinkEvents === 0 && leg.visibleThinkingBlocks === 0
    && leg.rawMarkerHits === 0 && leg.answerVisible && leg.terminal === 'COMPLETE' && leg.done
    && leg.debugStorage.turnCount > 0 && leg.debugStorage.thinkEvents === 0 && leg.debugStorage.rawMarkerHits === 0));
  assert.equal(proof.legs[0].responseSha256, proof.legs[1].responseSha256);
  console.log('Inherited absolute telemetry configuration cannot escape the fixture boundary');
}finally{tap.closeAllConnections();await new Promise(done=>tap.close(done));}
