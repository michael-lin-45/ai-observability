"""Derive a create-only deployment release from qualified, identical production artifacts."""
import argparse
import copy
import datetime
import hashlib
import importlib.util
import json
from pathlib import Path
import shutil
import stat
import subprocess
import time

from jiuwen_candidate_build import complete_tree_manifest, filesystem_path, support_tool


def sha(path):
    with filesystem_path(Path(path)).open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def require(condition, reason):
    if not condition: raise RuntimeError(reason)


def read(path):
    return json.loads(Path(path).read_text(encoding='utf-8'))


def write_new(path, value):
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open('x', encoding='utf-8', newline='\n') as stream:
        json.dump(value, stream, ensure_ascii=False, indent=2)
        stream.write('\n')
    path.chmod(stat.S_IREAD)


def copy_exact(source, target, expected):
    source, target = filesystem_path(Path(source)), filesystem_path(Path(target))
    require(not source.is_symlink() and source.is_file() and sha(source) == expected, 'DEPLOYMENT_COPY_INPUT_DRIFT')
    if target.exists(): raise FileExistsError(str(target))
    target.parent.mkdir(parents=True, exist_ok=True)
    with source.open('rb') as incoming, target.open('xb') as outgoing:
        shutil.copyfileobj(incoming, outgoing)
    require(not target.samefile(source) and sha(target) == expected and sha(source) == expected, 'DEPLOYMENT_COPY_DRIFT')
    target.chmod(stat.S_IREAD)


def qualified_parent(base, certificate):
    record = read(certificate)
    require(record.get('complete') is True, 'DEPLOYMENT_PARENT_NOT_CERTIFIED')
    require(sha(base/'sut-manifest-experiment.json') == record.get('manifestSha256')
            and sha(base/'role-lock.json') == record.get('roleLockSha256'), 'DEPLOYMENT_PARENT_LOCK_DRIFT')
    manifest, lock = read(base/'sut-manifest-experiment.json'), read(base/'role-lock.json')
    require(sha(base/'source-lock.json') == manifest['baseline'].get('sourceLockSha256'), 'DEPLOYMENT_PARENT_SOURCE_DRIFT')
    return manifest, lock


def committed(workspace, path):
    relative = Path(path).resolve().relative_to(workspace.resolve()).as_posix()
    blob = subprocess.check_output(['git','-C',str(workspace),'show','HEAD:'+relative])
    actual = Path(path).read_bytes()
    require(actual.replace(b'\r\n', b'\n') == blob.replace(b'\r\n', b'\n'), 'DEPLOYMENT_UNCOMMITTED_INPUT')
    return {'path':relative,'sha256':sha(path),'gitBlobSha256':hashlib.sha256(blob).hexdigest()}


def copy_tree(source, destination, expected):
    require(complete_tree_manifest(source) == expected, 'DEPLOYMENT_TREE_INPUT_DRIFT')
    destination.mkdir(parents=True, exist_ok=False)
    for name, digest in expected.items(): copy_exact(source/name, destination/name, digest)
    require(complete_tree_manifest(destination) == expected == complete_tree_manifest(source), 'DEPLOYMENT_TREE_COPY_DRIFT')


def derive(base, certificate, workspace, preview, destination):
    started = datetime.datetime.now(datetime.timezone.utc).isoformat(); timer = time.monotonic()
    base, workspace, preview, destination = [Path(p).resolve() for p in (base,workspace,preview,destination)]
    require(not destination.exists() and not destination.is_relative_to(base) and not base.is_relative_to(destination), 'DEPLOYMENT_DESTINATION_INVALID')
    manifest, lock = qualified_parent(base, certificate)
    parent_manifest_sha, parent_lock_sha = sha(base/'sut-manifest-experiment.json'), sha(base/'role-lock.json')
    committed_certificate = committed(workspace, certificate)
    scripts = ('start-jiuwen-consumer-native.py','private_local_file.py','run-jiuwen-native-window.py','serve-jiuwen-frozen-ui.mjs','jiuwen-durable-deployment.py')
    launchers = {name: support_tool(workspace, name) for name in scripts}
    tool_paths = list(launchers.values())
    tool_paths += [Path(__file__).resolve(),Path(__file__).with_name('jiuwen_candidate_build.py').resolve()]
    tools = []
    for path in tool_paths:
        owner = workspace
        if path in (launchers['jiuwen-durable-deployment.py'], launchers['serve-jiuwen-frozen-ui.mjs']):
            owner = path.parents[2]
        record = committed(owner, path)
        if owner != workspace:
            record['repository'] = 'service-app-demo'
            record['commit'] = subprocess.check_output(['git','-C',str(owner),'rev-parse','HEAD'],text=True).strip()
        tools.append(record)
    producer = subprocess.check_output(['git','-C',str(workspace),'rev-parse','HEAD'],text=True).strip()
    generator_path = launchers['jiuwen-durable-deployment.py']
    spec=importlib.util.spec_from_file_location('deployment_generator',generator_path)
    generator=importlib.util.module_from_spec(spec);spec.loader.exec_module(generator)
    ports, profile, collector = [read(preview/name) for name in ('native-endpoints.json','durable-push-profile.json','collector-config.json')]
    for role in generator.ROLES: generator.agent_properties(profile,ports,role)
    generator.validate_collector_configuration(collector,ports)
    require(set(manifest['modules']) == {'bank-'+role+'-agent-runtime' for role in generator.ROLES}, 'DEPLOYMENT_ROLE_SET_INVALID')
    for item in [*manifest['modules'].values(),*lock['frozen_artifacts'].values()]:
        path=Path(item['path'])
        require(path.resolve().is_relative_to(base) and sha(path)==item['sha256'], 'DEPLOYMENT_PARENT_ARTIFACT_DRIFT')
    destination.mkdir(parents=True, exist_ok=False)
    for name in ('source-lock.json','output-attestation.json'): copy_exact(base/name,destination/name,sha(base/name))
    child = copy.deepcopy(manifest)
    for name,item in child['modules'].items():
        source=Path(item['path']);target=destination/'sut-artifacts'/source.name
        copy_exact(source,target,item['sha256']);item['path']=str(target)
    frozen={}
    replacements={'launcher/'+name:path for name,path in launchers.items()}
    replacements['collector/config-demo.yaml']=preview/'collector-config.json'
    for key in sorted(set(lock['frozen_artifacts']) | set(replacements)):
        source=replacements.get(key,Path(lock['frozen_artifacts'].get(key,{}).get('path','')))
        expected=sha(source);target=destination/'supporting-artifacts'/key
        copy_exact(source,target,expected)
        frozen[key]={'source':str(source),'path':str(target),'sha256':expected,'bytes':target.stat().st_size,'independent_copy':True}
    ui,trees={},{}
    for name,item in lock['ui'].items():
        target=destination/'ui'/name;copy_tree(Path(item['root']),target,item['files'])
        ui[name]={**item,'root':str(target),'independent_copy':True}
    for name,item in lock.get('frozen_trees',{}).items():
        target=destination/'ui-runtime/node_modules' if name=='ui-runtime' else destination/'frozen-trees'/name
        copy_tree(Path(item['root']),target,item['files']);trees[name]={**item,'root':str(target),'independent_copy':True}
    for name in ('native-endpoints.json','durable-push-profile.json'):copy_exact(preview/name,destination/'config'/name,sha(preview/name))
    deployment_source={'schema':1,'producerCommit':producer,'tools':tools,'parentCertificate':committed_certificate,
                       'parentManifestSha256':parent_manifest_sha,'parentRoleLockSha256':parent_lock_sha,
                       'productionInputs':'same-byte qualified parent artifacts; original build/source locks retained'}
    write_new(destination/'deployment-source-lock.json',deployment_source)
    child.update(round=destination.parent.name,generatedAt=datetime.datetime.now(datetime.timezone.utc).isoformat())
    child['baseline'].update(deploymentWorktreeCommit=producer,
        deploymentSourceLockSha256=sha(destination/'deployment-source-lock.json'),nativeDatabaseMode='fresh-isolated-v1',
        nativeEndpointProfile={'path':'config/native-endpoints.json','sha256':sha(destination/'config/native-endpoints.json')},
        durablePushDeployment={'path':'config/durable-push-profile.json','sha256':sha(destination/'config/durable-push-profile.json'),'generatorSha256':sha(generator_path)},
        deploymentParent={'manifestSha256':parent_manifest_sha,'roleLockSha256':parent_lock_sha,'certificate':committed_certificate})
    write_new(destination/'sut-manifest-experiment.json',child)
    new_lock={**lock,'state':'qualified parent production bytes; new deployment release; runtime NOT_RUN',
              'ui':ui,'frozen_trees':trees,'frozen_artifacts':frozen,
              'files':{v['source']:{'sha256':v['sha256']} for v in frozen.values()},
              'candidateManifestSha256':sha(destination/'sut-manifest-experiment.json'),'deploymentWorktreeCommit':producer,
              'deploymentSourceLockSha256':sha(destination/'deployment-source-lock.json')}
    write_new(destination/'role-lock.json',new_lock)
    qualified_parent(base,certificate)
    require(sha(base/'sut-manifest-experiment.json')==parent_manifest_sha and sha(base/'role-lock.json')==parent_lock_sha,'DEPLOYMENT_PARENT_CHANGED')
    for path,record in zip(tool_paths,tools):require(sha(path)==record['sha256'],'DEPLOYMENT_TOOL_CHANGED')
    receipt={'complete':True,'scope':'new deployment copy only; runtime/native/funds NOT_RUN','startedAt':started,
             'endedAt':datetime.datetime.now(datetime.timezone.utc).isoformat(),'elapsedSeconds':round(time.monotonic()-timer,3),
             'producerCommit':producer,'parentManifestSha256':parent_manifest_sha,'manifestSha256':sha(destination/'sut-manifest-experiment.json'),
             'roleLockSha256':sha(destination/'role-lock.json'),'deploymentSourceLockSha256':sha(destination/'deployment-source-lock.json'),
             'modules':len(child['modules']),'supportArtifacts':len(frozen),'uiFiles':{k:len(v['files']) for k,v in ui.items()},
             'treeFiles':{k:len(v['files']) for k,v in trees.items()},'independentCopies':True,'databaseCreated':False}
    write_new(destination/'deployment-copy-receipt.json',receipt)
    return receipt


def main():
    p=argparse.ArgumentParser(description=__doc__)
    for name in ('parent','certificate','workspace','preview','destination'):p.add_argument('--'+name,type=Path,required=True)
    args=p.parse_args();print(json.dumps(derive(args.parent,args.certificate,args.workspace,args.preview,args.destination)))


if __name__=='__main__':main()
