"""M7 original Intent factory/installer/callable boundary; no model, HTTP or native claim."""
from __future__ import annotations
import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess
import time
import uuid
import zipfile
from jiuwen_candidate_build import build_environment

ROOT = Path(__file__).resolve().parents[2]
BANK = Path('D:/GitHub/closures/r37-sp-solution-1030/common/example/bank-intent-acceptance-demo')
REPOSITORY = Path('D:/GitHub/closures/r37-sp-verification-1031/repository')
JAVA = Path('C:/Program Files/Java/jdk-17/bin')
PHASES = ['calculator', 'invalid-return', 'virtual-fallback', 'virtual-remote-reject', 'calculator-after-reject']
ORIGINS = frozenset([
    'com.openjiuwen.example.bankintent.intent.runtime.IntentAgentApplication',
    'com.openjiuwen.example.bankintent.agent.BankTools',
    'com.openjiuwen.example.bankintent.agent.BankDemoAgentFactory',
    'com.openjiuwen.service.adapters.agentcore.ext.agentfw.IntentDeepAgentInstaller',
    'com.openjiuwen.agents.intent.deepagent.IntentDeepAgentBinder',
    'com.openjiuwen.agents.intent.deepagent.IntentRoutingRail',
    'com.bankdemo.jiuwen.result.meter.NativeToolMeterObservation',
    'com.bankdemo.jiuwen.result.meter.OwnedSdkNativeMeterSource',
    'com.bankdemo.jiuwen.result.meter.NativeExecutionMeterRail'])

def sha(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open('rb') as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b''):
            digest.update(chunk)
    return digest.hexdigest()

def snapshot(base: Path) -> dict:
    access = Path('\\\\?\\' + str(base.resolve()))
    return {str(p.relative_to(access)): sha(p) for p in sorted(access.rglob('*')) if p.is_file()}

def verify_receipt(result: dict, *, pid: int, nonce: str, business: bool, native: bool) -> None:
    if result.get('version') != 'bank-dynamic-meter-result/v1' or type(result.get('pid')) is not int or result.get('pid') != pid or result.get('nonce') != nonce:
        raise ValueError('M7_RECEIPT_IDENTITY')
    if result.get('business') is not business or result.get('native') is not native or result.get('sourceClosed') is not True or type(result.get('originalCalls')) is not int or result.get('originalCalls') != 5:
        raise ValueError('M7_RECEIPT_CONTRACT')
    rows = result.get('phases')
    if not isinstance(rows, list) or not all(isinstance(r,dict) for r in rows) or [r.get('phase') for r in rows] != PHASES:
        raise ValueError('M7_PHASE_COMPLETENESS')
    for row, count in zip(rows, [1, 2, 2, 2, 3]):
        expected = {'bank_calculator': count} if business and native else {}
        counts=row.get('counts')
        if not isinstance(counts,dict) or any(type(v) is not int for v in counts.values()) or type(row.get('pointCount')) is not int or counts != expected or row.get('pointCount') != (1 if expected else 0):
            raise ValueError('M7_PHASE_COUNTS')
    if not isinstance(result.get('origins'), dict) or set(result['origins']) != ORIGINS:
        raise ValueError('M7_ORIGIN_COMPLETENESS')
    for origin in result['origins'].values():
        if not isinstance(origin,dict) or set(origin) != {'artifact','artifactSha256','classSha256'} or not isinstance(origin['artifact'],str) or not origin['artifact']:
            raise ValueError('M7_ORIGIN_SHAPE')
        for key in ['artifactSha256','classSha256']:
            value=origin[key]
            if not isinstance(value,str) or len(value)!=64 or any(c not in '0123456789abcdef' for c in value):raise ValueError('M7_ORIGIN_SHA_SHAPE')

def verify_origins(origins: dict, artifacts: dict) -> None:
    if set(origins)!=ORIGINS:raise ValueError('M7_ORIGIN_COMPLETENESS')
    for name,origin in origins.items():
        if artifacts.get(origin['artifact']) != origin['artifactSha256']:raise ValueError('M7_ORIGIN_MISMATCH')
        if sha(Path(origin['artifact'])) != origin['artifactSha256']:raise ValueError('M7_ORIGIN_FILE_SHA')
        with zipfile.ZipFile(origin['artifact']) as jar:
            if hashlib.sha256(jar.read(name.replace('.','/')+'.class')).hexdigest()!=origin['classSha256']:
                raise ValueError('M7_ORIGIN_CLASS_SHA')

def run_owned(command: list[str], directory: Path, name: str, env: dict, processes: list, timeout: float) -> dict:
    process = None
    record = {'name': name, 'actualExit':None, 'natural':False, 'commandSha256': hashlib.sha256(json.dumps(command).encode()).hexdigest()}
    primary=None
    try:
        with (directory / (name + '.log')).open('wb') as log:
            process = subprocess.Popen(command, cwd=directory, env=env, stdout=log, stderr=subprocess.STDOUT)
            record['pid'] = process.pid
            try:
                record['actualExit'] = process.wait(timeout=timeout)
                record['natural'] = True
            except subprocess.TimeoutExpired:
                record['timedOut'] = True
                raise
    except BaseException as error:
        primary=error;record['failureKind']=type(error).__name__
        raise
    finally:
        try:
            if process is not None:
                if process.poll() is None:
                    process.kill()
                    record.update(actualExit=process.wait(timeout=15), natural=False)
                elif record['actualExit'] is None:record['actualExit']=process.returncode
        except BaseException as error:
            record['cleanupFailureKind']=type(error).__name__
            if primary is None:raise
        finally:
            processes.append(record)
    return record

def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--manifest', required=True, type=Path)
    parser.add_argument('--manifest-sha256', required=True)
    parser.add_argument('--provenance', required=True, type=Path)
    parser.add_argument('--output', required=True, type=Path)
    args = parser.parse_args()
    out = args.output.resolve(); out.mkdir(parents=True, exist_ok=False)
    processes, cases = [], []
    result = {'complete': False, 'processes': processes, 'cases': cases, 'primaryError':None, 'guardFailures':[]}
    fixture = ROOT / 'test/observability/fixtures/BankDynamicMeterCarrier.java'
    tools=[Path(__file__).resolve(),fixture,ROOT/'test/observability/test_jiuwen_dynamic_meter.py']
    baseline={};artifacts={};before=None;class_before=None;dependencies=None
    def bank_sources():
        access=Path('\\\\?\\'+str(BANK.resolve()))
        return {str(p.relative_to(access)):sha(p) for p in sorted(access.rglob('*')) if p.is_file()
                and 'target' not in p.relative_to(access).parts and (p.name=='pom.xml' or 'src' in p.relative_to(access).parts)}
    def classes():
        return {module: snapshot(BANK / module / 'target/classes') for module in baseline['classes']}
    def argfile(path: Path, values: list[str]):
        if any('"' in v or '\n' in v or '\r' in v for v in values):
            raise ValueError('M7_ARGFILE_VALUE')
        path.write_text('\n'.join('"' + v.replace('\\', '/') + '"' for v in values) + '\n', encoding='utf-8')
    try:
        result['toolsBefore']={str(p.relative_to(ROOT)):sha(p) for p in tools}
        result['fixtureBefore']=sha(fixture)
        baseline=json.loads(args.provenance.read_text(encoding='utf-8'));result['provenanceSha256']=sha(args.provenance)
        before=bank_sources();class_before=classes();dependencies=snapshot(REPOSITORY)
        result.update(sourceBefore=before,classesBefore=class_before,dependencyBefore=dependencies)
        if before!=baseline['source'] or class_before!=baseline['classes'] or dependencies!=baseline['dependencies']:raise ValueError('M7_M3_BASELINE_DRIFT')
        if sha(args.manifest)!=args.manifest_sha256:raise ValueError('M7_MANIFEST_SHA')
        result['manifestSha256']=args.manifest_sha256
        manifest=json.loads(args.manifest.read_text(encoding='utf-8'))
        if manifest.get('version')!='bank-dynamic-meter-input/v1' or len(manifest.get('classpath',[]))!=178:raise ValueError('M7_INPUT_SHAPE')
        artifacts={str(Path(r['path']).resolve()):r['sha256'] for r in manifest['classpath']}
        if len(artifacts)!=178 or any(not Path(p).is_file() or sha(Path(p))!=v for p,v in artifacts.items()):raise ValueError('M7_ARTIFACTS')
        cp=os.pathsep.join(artifacts);environment=build_environment(os.environ,JAVA/'java.exe',out)
        compiled = out / 'classes'; compiled.mkdir()
        compile_args = out / 'compile.args'; argfile(compile_args, ['-encoding', 'UTF-8', '-cp', cp, '-d', str(compiled), str(fixture)])
        compile_result = run_owned([str(JAVA/'javac.exe'), '@'+str(compile_args)], out, 'compile', environment, processes, 90)
        if compile_result['actualExit'] != 0: raise ValueError('M7_COMPILE_FAILED')
        for business, native in [(False, True), (True, False), (True, True)]:
            case = out / ('business-' + str(business).lower() + '-native-' + str(native).lower());case.mkdir()
            nonce = uuid.uuid4().hex; receipt = case / 'receipt.json'; config = case / 'child.properties'
            values = dict(ownedRoot=str(case), receipt=str(receipt), manifest=str(args.manifest.resolve()), manifestSha256=args.manifest_sha256,
                          business=str(business).lower(), native=str(native).lower(), nonce=nonce)
            config.write_text('\n'.join(k+'='+v.replace('\\','/') for k,v in values.items())+'\n',encoding='utf-8')
            try:
                child_args = case / 'run.args';argfile(child_args, ['-cp', str(compiled)+os.pathsep+cp, 'BankDynamicMeterCarrier', str(config)])
                process = run_owned([str(JAVA/'java.exe'), '@'+str(child_args)], case, 'child', environment, processes, 90)
                row = dict(business=business, native=native, **process);cases.append(row)
                if process['actualExit'] != 0:row['failure'] = 'M7_CHILD_FAILED';continue
                data = json.loads(receipt.read_text(encoding='utf-8'));verify_receipt(data, pid=process['pid'], nonce=nonce, business=business, native=native)
                verify_origins(data['origins'],artifacts)
                row.update(receiptSha256=sha(receipt), complete=True)
            finally:config.unlink(missing_ok=True)
        result['complete'] = len(cases) == 3 and all(row.get('complete') is True for row in cases)
    except BaseException as error:
        result['primaryError']={'kind':type(error).__name__}
        if isinstance(error,ValueError) and str(error).startswith('M7_'):result['primaryError']['code']=str(error)
        result['complete']=False
    finally:
        checks=[('toolsAfter','toolsStable',lambda:{str(p.relative_to(ROOT)):sha(p) for p in tools},result.get('toolsBefore')),
                ('fixtureAfter','fixtureStable',lambda:sha(fixture),result.get('fixtureBefore')),
                ('sourceAfter','sourceStable',bank_sources,before),('classesAfter','classesStable',classes,class_before),
                ('dependencyAfter','dependencyStable',lambda:snapshot(REPOSITORY),dependencies),
                ('manifestAfterSha256','manifestStable',lambda:sha(args.manifest),result.get('manifestSha256')),
                ('provenanceAfterSha256','provenanceStable',lambda:sha(args.provenance),result.get('provenanceSha256')),
                ('artifactAfter','artifactsStable',lambda:{p:sha(Path(p)) for p in artifacts},artifacts or None)]
        for field,flag,read,expected in checks:
            result[flag]=False
            try:
                result[field]=read();result[flag]=expected is not None and result[field]==expected
            except BaseException as error:result['guardFailures'].append({'field':field,'kind':type(error).__name__})
        result['complete']=result['complete'] and result['primaryError'] is None and not result['guardFailures'] and all(result[flag] for _,flag,_,_ in checks)
        result['actualExit'] = 0 if result['complete'] else 1
        with (out/'summary.json').open('x',encoding='utf-8') as stream:json.dump(result,stream,indent=2)
    print(json.dumps({k:result[k] for k in ['complete','actualExit','sourceStable','classesStable','dependencyStable','artifactsStable']}))
    return result['actualExit']

if __name__ == '__main__':
    raise SystemExit(main())
