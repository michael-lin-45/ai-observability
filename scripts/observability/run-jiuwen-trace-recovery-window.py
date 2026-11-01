"""Explicit, separately bound backend Trace-source deployment overlay."""

import re
import argparse
import hashlib
import importlib.util
import json
import sys
from pathlib import Path

KEYS={'schemaVersion','profileId','systemKey','entryProfileId','overlaySha256','baseOverlay','rootBinding',
      'manifestSha256','roleLockSha256','recoveryProfileSha256','moneyProfileSha256','backendSha256'}
HASHES={'overlaySha256','manifestSha256','roleLockSha256','recoveryProfileSha256','moneyProfileSha256','backendSha256'}
BLOCKED=('observabilitytracerootfactbinding','javatooloptions','jdkjavaoptions','javaoptions',
         'springapplicationjson','springconfig','springprofiles')

def require(value,code='TRACE_DEPLOY_INPUT_INVALID'):
    if not value:raise RuntimeError(code)

def normalized(value):return ''.join(c.lower() for c in value if c.isalnum())

def clean_environment(environment):
    return {k:v for k,v in environment.items() if not normalized(k).startswith(BLOCKED)}

def sha(path):return hashlib.sha256(Path(path).read_bytes()).hexdigest()

def read_bound_json(path,expected,limit=16384):
    def unique(pairs):
        result={}
        for key,value in pairs:
            require(key not in result);result[key]=value
        return result
    try:
        path=Path(path)
        require(type(expected) is str and re.fullmatch('[0-9a-f]{64}',expected))
        require(path.is_file() and not path.is_symlink() and path.stat().st_size<=limit)
        raw=path.read_bytes();require(len(raw)<=limit and hashlib.sha256(raw).hexdigest()==expected)
        return json.loads(raw,object_pairs_hook=unique)
    except (OSError,ValueError,TypeError):
        raise RuntimeError('TRACE_DEPLOY_INPUT_INVALID') from None

def prepare_process(command, environment, backend, binding_file, binding_sha):
    for arg in command:
        key=arg[2:].split('=',1)[0] if arg.startswith('--') or arg.lower().startswith('-d') else ''
        require(not normalized(key).startswith('observabilitytracerootfactbinding'),'TRACE_DEPLOY_OPTIONS_CONFLICT')
    result=list(command)
    if '-jar' in result:
        index=result.index('-jar')+1
        require(index<len(result))
        if Path(result[index]).resolve()==Path(backend).resolve():
            result += ['--observability.trace.root-fact-binding.enabled=true',
                       '--observability.trace.root-fact-binding.file='+str(binding_file),
                       '--observability.trace.root-fact-binding.sha256='+binding_sha]
    return result,clean_environment(environment)

def validate_shape(profile):
    require(type(profile) is dict and set(profile)==KEYS)
    require(type(profile['schemaVersion']) is int and profile['schemaVersion']==1
            and profile['profileId']=='bank-trace-root-fact-binding-v1'
            and profile['systemKey']=='mobile-bank-jiuwen-java'
            and profile['entryProfileId']=='consumer-restricted-recovery-v1')
    for key in HASHES:require(type(profile[key]) is str and re.fullmatch('[0-9a-f]{64}',profile[key]))
    for key in ['baseOverlay','rootBinding']:
        value=profile[key];require(type(value) is dict and set(value)=={'path','sha256'})
        require(type(value['path']) is str and bool(value['path'])
                and Path(value['path']).is_absolute()
                and type(value['sha256']) is str and re.fullmatch('[0-9a-f]{64}',value['sha256']))

def load_deployment(file,expected_sha,release,recovery,money,entrypoint):
    try:
        profile=read_bound_json(file,expected_sha);validate_shape(profile)
        release=Path(release).resolve()
        require(not any((p/'NOT_QUALIFIED.json').exists() for p in [release,release.parent]),'TRACE_DEPLOY_NOT_QUALIFIED')
        require(sha(entrypoint)==profile['overlaySha256'])
        manifest=release/'sut-manifest-experiment.json';lock=release/'role-lock.json'
        require(sha(manifest)==profile['manifestSha256'] and sha(lock)==profile['roleLockSha256'])
        require(sha(recovery)==profile['recoveryProfileSha256'] and sha(money)==profile['moneyProfileSha256'])
        declared=read_bound_json(lock,profile['roleLockSha256'],4*1024*1024)['frozen_artifacts']['backend']
        require(type(declared['path']) is str and Path(declared['path']).is_absolute())
        backend=Path(declared['path']).resolve()
        require(declared['sha256']==profile['backendSha256']==sha(backend))
        overlay=profile['baseOverlay'];require(Path(overlay['path']).is_file() and not Path(overlay['path']).is_symlink())
        require(sha(overlay['path'])==overlay['sha256'])
        require(read_bound_json(recovery,profile['recoveryProfileSha256'])['overlay_sha256']==overlay['sha256'])
        root_file=Path(profile['rootBinding']['path']).resolve()
        root=read_bound_json(profile['rootBinding']['path'],profile['rootBinding']['sha256'],8192)
        fixed={'schemaVersion':1,'systemKey':'mobile-bank-jiuwen-java','rootServiceName':'intent-bank-router',
               'sessionProducer':'mobile-bank-jiuwen-java-e2e','entryProfileId':'consumer-restricted-recovery-v1'}
        require(type(root) is dict and root==fixed and type(root.get('schemaVersion')) is int)
        return {'profile':profile,'backend':backend,'rootFile':root_file,'descriptorSha256':expected_sha,
                'descriptorPath':str(Path(file).resolve()),'entrypoint':str(Path(entrypoint).resolve())}
    except (OSError,ValueError,KeyError,TypeError):
        raise RuntimeError('TRACE_DEPLOY_INPUT_INVALID') from None

def install_controller(controller,binding):
    original_cleaner=controller.clean_money_environment
    controller.clean_money_environment=lambda env:clean_environment(original_cleaner(env))
    original=controller.subprocess
    class BackendProcesses:
        def __getattr__(self,key):return getattr(original,key)
        def Popen(self,command,**kwargs):
            # Repeat immutable input guards for initial spawn and every controlled restart.
            require(sha(binding['backend'])==binding['profile']['backendSha256'],'TRACE_DEPLOY_ARTIFACT_DRIFT')
            require(sha(binding['rootFile'])==binding['profile']['rootBinding']['sha256'],'TRACE_DEPLOY_PROFILE_DRIFT')
            command,environment=prepare_process(command,kwargs.get('env',{}),binding['backend'],binding['rootFile'],
                                                binding['profile']['rootBinding']['sha256'])
            return original.Popen(command,**dict(kwargs,env=environment))
    controller.subprocess=BackendProcesses()

def receipt_inputs(inputs,binding):
    extra={'descriptorSha256':binding['descriptorSha256'],'entrypoint':binding['entrypoint'],
           'backendSha256':binding['profile']['backendSha256'],'rootBinding':binding['profile']['rootBinding']}
    return dict(inputs,trace_root_fact_binding=extra)

def main(argv=None):
    values=list(sys.argv[1:] if argv is None else argv)
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--trace-binding-deployment',type=Path,required=True)
    parser.add_argument('--trace-binding-deployment-sha256',required=True)
    for field in ['release','recovery-profile','money-profile']:parser.add_argument('--'+field,type=Path,required=True)
    args,_=parser.parse_known_args(values)
    binding=load_deployment(args.trace_binding_deployment,args.trace_binding_deployment_sha256,args.release,
                            args.recovery_profile,args.money_profile,__file__)
    source=binding['profile']['baseOverlay']['path']
    spec=importlib.util.spec_from_file_location('bound_trace_recovery_base',source)
    base=importlib.util.module_from_spec(spec);spec.loader.exec_module(base)
    original_install=base.install
    def install(controller,profile):
        original_install(controller,profile)
        install_controller(controller,binding)
    base.install=install
    original_receipt=base.bind_receipt
    def receipt(data,inputs,resume):
        # New data only. Old receipts fail resume comparison; no state rewrite/migration.
        original_receipt(data,receipt_inputs(inputs,binding),resume)
    base.bind_receipt=receipt
    delegated=[];index=0
    while index<len(values):
        value=values[index]
        if value in ['--trace-binding-deployment','--trace-binding-deployment-sha256']:
            index+=2;continue
        if value.startswith('--trace-binding-deployment=') or value.startswith('--trace-binding-deployment-sha256='):
            index+=1;continue
        delegated.append(value);index+=1
    return base.main(delegated)

if __name__=='__main__':
    try:main()
    except Exception:
        # The trusted base may still raise unexpected text. Never serialize it.
        print('TRACE_RECOVERY_WINDOW_FAILED',file=sys.stderr)
        raise SystemExit(1)
