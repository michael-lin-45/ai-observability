"""T4-AUTH actual packaged-library load/creation/revocation proof; no bank HTTP/native or funds window."""
import argparse
import datetime
import hashlib
import json
import os
from pathlib import Path
import socket
import sys
import xml.etree.ElementTree as ET
import zipfile
from urllib.parse import unquote,urlparse

import jiuwen_candidate_build as b
from jiuwen_money_http import OwnedRedis,redis
from jiuwen_shadow_first_create import argfile,normalize_classpath


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    for name in ('module','repository','java','redis','evidence'):parser.add_argument('--'+name,type=Path,required=True)
    args=parser.parse_args();args.evidence.mkdir(parents=True)
    root=Path(__file__).resolve().parents[2];artifact=args.module/'target/business-result-0.1.2.jar'
    xml=args.module/'target/surefire-reports/TEST-com.bankdemo.jiuwen.result.BankDemoSessionOwnershipTest.xml'
    props={p.get('name'):p.get('value') for p in ET.parse(xml).getroot().find('properties')}
    cp=normalize_classpath(props.get('surefire.test.class.path') or props['java.class.path'],args.module)
    jars=[p for p in cp if p.suffix=='.jar']
    b.require(all(p.resolve().is_relative_to(args.repository.resolve()) for p in jars),'IDENTITY_FOREIGN_JAR')
    source=root/'test/observability/fixtures/BankDemoIdentityArchiveProcess.java';copied=args.evidence/source.name
    with copied.open('xb') as out:out.write(source.read_bytes())
    b.require(b.sha(source)==b.sha(copied),'IDENTITY_SOURCE_COPY_DRIFT')
    classes=args.evidence/'classes';classes.mkdir();temp=args.evidence/'temp';temp.mkdir()
    env=b.build_environment(os.environ,args.java,temp)
    compilation=args.evidence/'compile';compilation.mkdir();file=compilation/'javac.args'
    argfile(file,['-encoding','UTF-8','-cp',os.pathsep.join(map(str,[artifact,*jars])),'-d',str(classes),str(copied)])
    compile_exit=b.owned_command([str(args.java.with_name('javac.exe')),'@'+str(file)],root,env,compilation/'stdout.log')
    b.require(compile_exit['actual_exit']==0,'IDENTITY_COMPILE_FAILED')
    b.require(b.sha(source)==b.sha(copied),'IDENTITY_SOURCE_COPY_DRIFT')
    inputs=[artifact,source,copied,xml,*jars,Path(__file__).resolve()]
    inputs += [Path(m.__file__).resolve() for n,m in sys.modules.copy().items() if n.startswith('jiuwen_') and getattr(m,'__file__',None)]
    manifest={str(p):b.sha(p) for p in inputs}
    b.write(args.evidence/'input-before.json',manifest)
    server=None;primary=None;report=dict(complete=False,startedAtUtc=datetime.datetime.now(datetime.timezone.utc).isoformat())
    try:
        server=OwnedRedis(args.evidence,args.redis);run=args.evidence/'run';run.mkdir();java_args=run/'java.args'
        argfile(java_args,['-Dfile.encoding=UTF-8','-Djava.io.tmpdir='+str(temp),'-cp',os.pathsep.join(map(str,[classes,artifact,*jars]))])
        command=[str(args.java),'@'+str(java_args),'bankidentity.testsupport.BankDemoIdentityArchiveProcess',
                 str(server.port),str(server.process.pid),str(args.evidence/'loaded.json')]
        b.write(run/'command.json',dict(argv=command,cwd=str(root)))
        actual=b.owned_command(command,root,env,run/'stdout.log');b.require(actual['actual_exit']==0,'IDENTITY_JAR_EXECUTION_FAILED')
        observed=json.loads((args.evidence/'loaded.json').read_bytes());b.require(observed['verified'] and len(observed['loadedClasses'])==8,'IDENTITY_JAR_NOT_VERIFIED')
        with zipfile.ZipFile(artifact) as archive:
            for cls,item in observed['loadedClasses'].items():
                path=unquote(urlparse(item['source']).path)
                if os.name=='nt' and path.startswith('/') and path[2:3]==':':path=path[1:]
                b.require(Path(path).resolve()==artifact.resolve(),'IDENTITY_NOT_LOADED_FROM_CURRENT_JAR')
                b.require(hashlib.sha256(archive.read(cls.replace('.','/')+'.class')).hexdigest()==item['sha256'],'IDENTITY_CLASS_BYTES_CHANGED')
        report.update(loaded=observed,javaActual=actual,complete=True)
    except BaseException as failure:primary=failure;report.update(errorType=type(failure).__name__,errorCode=str(failure))
    finally:
        if server is not None:
            try:
                if server.process.poll() is None:
                    b.require(('process_id:'+str(server.process.pid)).encode() in redis(server.port,'INFO','server').splitlines(),'IDENTITY_REDIS_OWNER')
                    with socket.create_connection(('127.0.0.1',server.port),timeout=5) as client:client.sendall(b'*2\r\n$8\r\nSHUTDOWN\r\n$6\r\nNOSAVE\r\n')
                    server.process.wait(timeout=10)
            finally:server.close(args.evidence)
            report['redisActualExit']=server.process.returncode
            report['complete']=report['complete'] and server.process.returncode==0
        after={str(p):b.sha(p) for p in inputs};b.write(args.evidence/'input-after.json',after)
        report['inputsStable']=after==manifest;report['complete']=report['complete'] and report['inputsStable']
        report['endedAtUtc']=datetime.datetime.now(datetime.timezone.utc).isoformat();b.write(args.evidence/'result.json',report)
    if primary:raise primary
    return 0 if report['complete'] else 1


if __name__=='__main__':raise SystemExit(main())
