import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { execFileSync } from 'node:child_process';

const repo=process.cwd();
const build=path.resolve(process.env.JIUWEN_PROJECTION_BUILD || 'missing-explicit-build');
assert.ok(fs.existsSync(path.join(build,'classes/com/observability/repository/SpanCandidateBackfill.class')), 'explicit built projection classes required');
const reportDir=path.join(build,'surefire-reports');
const xml=fs.readFileSync(path.join(reportDir,fs.readdirSync(reportDir).find(x=>x.startsWith('TEST-')&&x.endsWith('.xml'))),'utf8');
const recorded=xml.match(/<property name="java.class.path" value="([^"]+)"/)[1].replaceAll('&amp;','&').replaceAll('&quot;','"');
const cp=[path.join(build,'classes'),...recorded.split(';').filter(x=>x.endsWith('.jar'))].join(';');
const home=fs.mkdtempSync(path.join(repo,'tmp/test/trace-candidate-operator-'));
const fixture=path.join(repo,'test/observability/fixtures/TraceProjectionOperatorFixture.java');
const wrapper=path.join(repo,'scripts/observability/backfill-trace-candidates.ps1');
function act(base,mode){return execFileSync('java',['-Dfile.encoding=UTF-8','-cp',cp,fixture,base,mode],{encoding:'utf8'}).trim();}
function setup(name) {
  const base=path.join(home,name);act(base,'create');
  const backup=base+'-backup.mv.db';fs.copyFileSync(base+'.mv.db',backup);
  return {base,backup};
}
function run(base,backup,apply=true) {
  const args=['-NoProfile','-File',wrapper,'-DatabasePath',base+'.mv.db','-BuildDirectory',build];
  if(apply) args.push('-Apply','-VerifiedBackupPath',backup,'-BatchSize','2');
  return JSON.parse(execFileSync('pwsh',args,{encoding:'utf8',stdio:['ignore','pipe','pipe']}).trim());
}
test('operator resumes partial projection using original backup then reruns idempotently',()=>{
  const {base,backup}=setup('resume');act(base,'partial');
  const first=run(base,backup);
  assert.equal(first.updated,3);assert.equal(first.remainingNull,0);assert.equal(first.allTraceIdsAndMinMaxEquivalent,true);
  assert.equal(first.sourceHashBefore,first.sourceHashAfter);
  const second=run(base,backup);
  assert.equal(second.updated,0);assert.equal(second.remainingNull,0);assert.equal(second.traceGroups,3);
});
test('preflight is physically read-only and does not add the projection schema',()=>{
  const {base,backup}=setup('readonly');const original=fs.readFileSync(base+'.mv.db');
  const result=run(base,backup,false);
  assert.equal(result.mode,'READ_ONLY_PREFLIGHT');assert.equal(result.projectionColumnPresent,false);
  assert.deepEqual(fs.readFileSync(base+'.mv.db'),original);
});
test('new source row requires a matching new backup and rejection leaves its NULL projection intact',()=>{
  const {base,backup}=setup('append');run(base,backup);act(base,'append');
  assert.throws(()=>run(base,backup), error=>error.stderr.toString().includes('BACKUP_SOURCE_SCHEMA_OR_CONTENT_DIFFERS_NO_WRITE'));
  assert.equal(act(base,'null-count'),'1');
});
test('source schema drift cannot be mistaken for projection-only resumability',()=>{
  const {base,backup}=setup('schema');act(base,'schema-drift');
  assert.throws(()=>run(base,backup), error=>error.stderr.toString().includes('BACKUP_SOURCE_SCHEMA_OR_CONTENT_DIFFERS_NO_WRITE'));
});
test('delivered schema keeps multi-system candidate scans bounded independently of noise rows',()=>{
  const output=execFileSync('java',['-Dfile.encoding=UTF-8','-cp',cp,
    path.join(repo,'test/observability/fixtures/TraceProjectionIndexBudget.java'),
    path.join(repo,'observability/backend/src/main/resources/schema.sql')],{encoding:'utf8'});
  assert.match(output,/INDEX_ENTRIES_SCANNED=\d+ NOISE_ROWS=10000 BUSINESS_ROWS=50/);
});
