"""Real signed COMPLETED callbacks in the two Root HELD settlement windows; no native/C04 claim."""
import argparse
import json
import os
from pathlib import Path
import xml.etree.ElementTree as ET
from jiuwen_root_response_loss_http import run_case
from jiuwen_root_recovery_oracle import validate_case_on_disk
from jiuwen_restricted_recovery import require,runtime_overlay
from jiuwen_shadow_first_create import normalize_classpath,dependency_snapshot,argfile,run_process

def main():
 p=argparse.ArgumentParser(description=__doc__)
 for name in ['module','evidence','java','redis','runtime-worktree','runtime-build-summary']:p.add_argument('--'+name,type=Path,required=True)
 names=[phase+'-'+entry for phase in ['before','after'] for entry in ['query','stream','legacy-query','legacy-stream']]
 p.add_argument('--case',choices=['all',*names],default='all');args=p.parse_args();args.module=args.module.resolve();args.evidence=args.evidence.resolve();args.evidence.mkdir(parents=True,exist_ok=False)
 os.environ['OPENJIUWEN_SERVICE_A2A_PUSH_NOTIFICATIONS']='true'
 suite=ET.parse(args.module/'target/surefire-reports/TEST-com.bankdemo.jiuwen.result.BankConfirmationRecoveryProcessTest.xml').getroot();props={x.get('name'):x.get('value') for x in suite.find('properties')}
 cp=normalize_classpath(props.get('surefire.test.class.path') or props.get('java.class.path') or '',args.module);overlay=runtime_overlay(args.runtime_worktree,args.runtime_build_summary);cp=[*overlay,*[x for x in cp if x not in overlay]]
 signature=Path(__file__).parent/'fixtures/BankCallbackVerificationProcess.java';pause=args.module/'src/test/java/bankjoint/testsupport/RootSettlementPause.java'
 inputs=[signature,*cp,args.module/'src',args.module/'pom.xml',*Path(__file__).parent.glob('*.py')];before=dependency_snapshot(inputs)
 compiled=args.evidence/'fixture-classes';compiled.mkdir();file=args.evidence/'compile.args'
 argfile(file,['-parameters','-encoding','UTF-8','-cp',os.pathsep.join(map(str,cp)),'-d',str(compiled),str(args.module/'src/test/java/bankjoint/testsupport/BankJointRecoveryProcess.java'),str(pause),str(signature.resolve())])
 actual=run_process([str(args.java.with_name('javac.exe')),'@'+str(file)],args.evidence/'compile.log');require(actual['actual_exit']==0,'COMPLETED_HELD_COMPILE')
 java_args=args.evidence/'java.args';argfile(java_args,['-cp',os.pathsep.join(map(str,[compiled,*cp]))]);baseline=dependency_snapshot([*inputs,compiled,file,java_args])
 report={'complete':False,'cases':{},'scope':__doc__};code=1
 try:
  for name in names if args.case=='all' else [args.case]:
   point='before-append' if name.startswith('before-') else 'after-append'
   report['cases'][name]=run_case(args,name,java_args,point)
   report.setdefault('postRunOracle',{})[name]=validate_case_on_disk(args.evidence/name,'m26')
  require(dependency_snapshot(inputs)==before and dependency_snapshot([*inputs,compiled,file,java_args])==baseline,'COMPLETED_HELD_INPUT_DRIFT');report.update(complete=True,sourceStable=True);code=0
 finally:
  report.update(actualExit=code,inputSha256=baseline);(args.evidence/'summary.json').write_text(json.dumps(report,ensure_ascii=False,indent=2),encoding='utf-8')
 return code

if __name__=='__main__':raise SystemExit(main())
