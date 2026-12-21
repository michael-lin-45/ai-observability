"""Launch an owned signed bank window from six immutable SUTs; never replace embedded libraries.

Secrets use the existing local model/token vault plus process environment. This script does
not create business facts, reset accounts, clear databases, or sign acceptance cases.
"""
import argparse, base64, datetime, hashlib, json, os, pathlib, socket, subprocess, sys, time, zipfile

ROLES = ["intent", "balance", "transfer", "wealth-advisor", "wealth-purchase", "general-assistant"]
IDS = ["intent-bank-router"] + [x + "-agent" for x in ROLES[1:]]
CORE_SHA = "8b3028f01c1141ee33445df460b136d35eabe20587c2eb113e210ccf3577f390"
SESSION_EVENT_ENV = "OPENJIUWEN_SERVICE_OTEL_SESSION_EVENTS_TOKEN"
DEFAULT_NATIVE_ENDPOINTS = {'reranker': 18099, **{role: 18200 + i for i, role in enumerate(ROLES)},
    'gateway': 18310, 'backend': 9090, 'collectorGrpc': 4317, 'collectorHttp': 4318,
    'collectorPrometheus': 9464, 'collectorHealth': 13133, 'collectorTelemetry': 8887,
    'mobile': 18478, 'observability': 8765, 'redis': 16381}

def occupied(port):
    with socket.socket() as s:
        s.settimeout(.2)
        return s.connect_ex(("127.0.0.1", port)) == 0

def read_json(path):
    return json.loads(path.read_text(encoding="utf-8-sig"))

def configured_model_name(value, override=None, environment=None):
    import re
    environment = os.environ if environment is None else environment
    selected = override or environment.get('MODEL_NAME') or value
    if not isinstance(selected, str): raise RuntimeError('NATIVE_MODEL_NAME_REQUIRED')
    placeholder = re.fullmatch(r'\$\{([^:}]+):(.*)\}', selected)
    if placeholder: selected = environment.get(placeholder[1], placeholder[2])
    if not selected or selected != selected.strip(): raise RuntimeError('NATIVE_MODEL_NAME_REQUIRED')
    return selected

def native_endpoints(release, redis_port=None):
    release = pathlib.Path(release)
    manifest = read_json(release / 'sut-manifest-experiment.json')
    declaration = manifest['baseline'].get('nativeEndpointProfile')
    if declaration is None:
        ports = {**DEFAULT_NATIVE_ENDPOINTS, 'redis': DEFAULT_NATIVE_ENDPOINTS['redis'] if redis_port is None else redis_port}
    else:
        if (type(declaration) is not dict or set(declaration) != {'path', 'sha256'}
                or declaration['path'] != 'config/native-endpoints.json'):
            raise RuntimeError('NATIVE_ENDPOINT_PROFILE_INVALID')
        source = release / declaration['path']
        for item in (source, source.parent, release):
            if item.is_symlink() or (hasattr(item, 'is_junction') and item.is_junction()):
                raise RuntimeError('NATIVE_ENDPOINT_PROFILE_LINKED')
        with source.open('rb') as stream: actual = hashlib.file_digest(stream, 'sha256').hexdigest()
        if actual != declaration['sha256']: raise RuntimeError('NATIVE_ENDPOINT_PROFILE_HASH')
        def unique(pairs):
            value = {}
            for key, item in pairs:
                if key in value: raise RuntimeError('NATIVE_ENDPOINT_DUPLICATE_KEY')
                value[key] = item
            return value
        ports = json.loads(source.read_text(encoding='utf-8'), object_pairs_hook=unique)
    if (type(ports) is not dict or set(ports) != set(DEFAULT_NATIVE_ENDPOINTS)
            or any(type(v) is not int or not 1024 <= v <= 65535 for v in ports.values())
            or len(set(ports.values())) != len(ports)):
        raise RuntimeError('NATIVE_ENDPOINT_SET_INVALID')
    # The current agent cards/discovery and gateway upstream are frozen at these ports.
    if any(ports[key] != DEFAULT_NATIVE_ENDPOINTS[key] for key in (*ROLES, 'gateway', 'reranker')):
        raise RuntimeError('NATIVE_BUSINESS_ENDPOINT_REMAP_NOT_SUPPORTED')
    if redis_port is not None and ports['redis'] != redis_port:
        raise RuntimeError('NATIVE_REDIS_ENDPOINT_CONFLICT')
    return ports

def verify_sources(closure_root, manifest_path, baseline):
    if baseline.get("sourceMode") == "snapshot":
        lock_path = manifest_path.resolve().parent / "source-lock.json"
        with lock_path.open("rb") as stream: lock_hash = hashlib.file_digest(stream, "sha256").hexdigest()
        if lock_path.is_symlink() or lock_hash != baseline.get("sourceLockSha256"):
            raise RuntimeError("SNAPSHOT_SOURCE_LOCK_HASH")
        lock = read_json(lock_path)
        if lock.get("sourceMode") != "snapshot" or pathlib.Path(lock["root"]).resolve() != closure_root.resolve():
            raise RuntimeError("SNAPSHOT_SOURCE_LOCK_ROOT")
        excluded = {"target", ".git", "logs", "node_modules", "dist", "coverage", ".cache", ".vite", "test-results", "playwright-report"}
        for tree in ("core", "runtime", "solution"):
            record = lock["sourceSnapshots"][tree]
            if record["commit"] != lock["revisions"][tree] or record["commit"] != baseline.get(tree + "Commit"):
                raise RuntimeError("SNAPSHOT_SOURCE_COMMIT_MISMATCH_" + tree)
            path = closure_root / tree
            if path.is_symlink() or (hasattr(path, "is_junction") and path.is_junction()):
                raise RuntimeError("SNAPSHOT_SOURCE_LINKED_" + tree)
            path = path.resolve()
            if os.name == "nt": path = pathlib.Path("\\\\?\\" + str(path))
            actual = {}
            def reject_link(item):
                if item.is_symlink() or (hasattr(item, "is_junction") and item.is_junction()):
                    raise RuntimeError("SNAPSHOT_SOURCE_LINKED_" + tree)
            reject_link(path)
            def unreadable(error): raise RuntimeError("SNAPSHOT_SOURCE_UNREADABLE_" + tree) from error
            for base, dirs, files in os.walk(path, onerror=unreadable):
                relative = pathlib.Path(base).relative_to(path)
                if "src" not in relative.parts: dirs[:] = [name for name in dirs if name not in excluded]
                for name in dirs: reject_link(pathlib.Path(base) / name)
                for name in files:
                    if name == ".git" or ("src" not in relative.parts and name == ".flattened-pom.xml"): continue
                    item = pathlib.Path(base) / name; reject_link(item)
                    with item.open("rb") as stream:
                        actual[item.relative_to(path).as_posix()] = hashlib.file_digest(stream, "sha256").hexdigest()
            if not actual or actual != record["scan"]:
                raise RuntimeError("SNAPSHOT_SOURCE_MISMATCH_" + tree)
        return
    if baseline.get("sourceMode") not in (None, "worktree"):
        raise RuntimeError("SOURCE_MODE_INVALID")
    for tree in ("core", "runtime", "solution"):
        path = closure_root / tree
        if subprocess.check_output(["git", "-C", str(path), "status", "--porcelain"]).strip():
            raise RuntimeError("SOURCE_TREE_DIRTY_" + tree)
        commit = subprocess.check_output(["git", "-C", str(path), "rev-parse", "HEAD"], text=True).strip()
        if commit != baseline.get(tree + "Commit"):
            raise RuntimeError("SOURCE_COMMIT_MISMATCH_" + tree)

def main():
    ap=argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--manifest",type=pathlib.Path,required=True)
    ap.add_argument("--data-dir",type=pathlib.Path,required=True)
    ap.add_argument("--closure-root",type=pathlib.Path,required=True)
    ap.add_argument("--vault-root",type=pathlib.Path,required=True)
    ap.add_argument("--model", help="override MODEL_NAME or the configured local chat model")
    ap.add_argument("--verify-only",action="store_true")
    ap.add_argument("--startup-budget",type=int,default=180)
    args=ap.parse_args()
    data=args.data_dir.resolve()
    manifest=read_json(args.manifest)
    endpoints=native_endpoints(args.manifest.parent)
    expected={"bank-"+r+"-agent-runtime" for r in ROLES}
    if manifest.get("role")!="experiment" or set(manifest.get("modules",{}))!=expected:
        raise RuntimeError("SUT_ROLE_OR_MODULE_SET_INVALID")
    baseline=manifest["baseline"]
    if baseline.get("sourceVersion")!="0.1.16" or baseline.get("coreSha256")!=CORE_SHA:
        raise RuntimeError("CORE_ROLE_LOCK_INVALID")
    verify_sources(args.closure_root, args.manifest, baseline)
    jars={}
    for r in ROLES:
        item=manifest["modules"]["bank-"+r+"-agent-runtime"]
        jar=pathlib.Path(item["path"]).resolve()
        if hashlib.file_digest(jar.open("rb"),"sha256").hexdigest()!=item["sha256"]:
            raise RuntimeError("SUT_HASH_MISMATCH_"+r)
        with zipfile.ZipFile(jar) as z:
            core=[n for n in z.namelist() if n.startswith("BOOT-INF/lib/agent-core-java-") and n.endswith(".jar")]
            ext=[n for n in z.namelist() if n.startswith("BOOT-INF/lib/agent-service-adapters-agentcore-ext-") and n.endswith(".jar")]
            app=[n for n in z.namelist() if n.startswith("BOOT-INF/lib/agent-service-app-") and n.endswith(".jar")]
            if len(core)!=1 or hashlib.sha256(z.read(core[0])).hexdigest()!=CORE_SHA or len(ext)!=1 or len(app)!=1:
                raise RuntimeError("SUT_DEPLOYMENT_LIBRARIES_INVALID_"+r)
            current=args.closure_root/"repository/com/openjiuwen/agent-service-app/0.1.3/agent-service-app-0.1.3.jar"
            if hashlib.sha256(z.read(app[0])).hexdigest()!=hashlib.file_digest(current.open("rb"),"sha256").hexdigest():
                raise RuntimeError("STALE_RUNTIME_SUT_"+r)
        jars[r]=jar
    if args.verify_only:
        print("SIX_SIGNED_DEPLOYMENT_SUTS_VERIFIED")
        return
    ports=[endpoints['reranker']]+[endpoints[role] for role in ROLES]
    if any(occupied(p) for p in ports):
        raise RuntimeError("NATIVE_WINDOW_PORT_OCCUPIED")
    # Only this owned directory is created; no deletion or shared DB manipulation.
    data.mkdir(parents=True,exist_ok=True)
    from private_local_file import require_private, write_private
    secrets_path=data/"service-pair-keys.local.json"
    if secrets_path.exists():
        require_private(secrets_path)
        secrets=read_json(secrets_path)
    else:
        secrets={agent:base64.b64encode(os.urandom(32)).decode() for agent in IDS[1:]}
        write_private(secrets_path, json.dumps(secrets).encode("utf-8"))
    import yaml
    defaults=yaml.safe_load((args.vault_root/"src/main/resources/application.yml").read_text(encoding="utf-8-sig"))
    local=yaml.safe_load((args.vault_root/"config/application-local.yml").read_text(encoding="utf-8-sig"))
    model=dict(defaults["models"]["chat"]); model.update(local["models"]["chat"])
    model_name=configured_model_name(model.get('model'), args.model)
    def resolve(value):
        import re
        m=re.fullmatch(r"\$\{([^:}]+):(.*)\}",str(value))
        return os.environ.get(m[1],m[2]) if m else str(value)
    key=os.environ.get("MODEL_API_KEY") or resolve(model["api-key"])
    base=os.environ.get("MODEL_API_BASE") or resolve(model["base-url"])
    ingest_value=(args.vault_root/"observability/backend/data/obs-ingest-token.txt").read_text(encoding="utf-8-sig").strip()
    if not key or not base or len(ingest_value)<32:
        raise RuntimeError("NATIVE_CREDENTIALS_REQUIRED")
    if not base.rstrip("/").endswith("/v1"): base=base.rstrip("/")+"/v1"
    env=dict(os.environ)
    for name in list(env):
        if name in ("SERVER__PORT","SPRING_PROFILES_ACTIVE","JAVA_TOOL_OPTIONS","_JAVA_OPTIONS") or name.startswith("JIUWEN_BR_PAIR_"):
            env.pop(name,None)
    env.update({"BANK_DEMO_LLM_API_KEY":key,"BANK_DEMO_LLM_API_BASE":base,
        "BANK_DEMO_LLM_MODEL_NAME":model_name,"BANK_DEMO_LLM_PROVIDER":"OpenAI",
        "BANK_DEMO_RERANKER_API_KEY":"dummy-reranker","BANK_DEMO_RERANKER_API_BASE":"http://127.0.0.1:"+str(endpoints['reranker']),
        "BANK_DEMO_RERANKER_MODEL_NAME":"local-mock"})
    env[SESSION_EVENT_ENV]=ingest_value
    demo=args.closure_root/"solution/common/example/bank-intent-acceptance-demo"
    state={"created_at":datetime.datetime.now(datetime.timezone.utc).isoformat(),"manifest":str(args.manifest.resolve()),"processes":[]}
    def spawn(role,command,cwd,process_env,port):
        log=data/(role+".log")
        with log.open("ab") as output:
            p=subprocess.Popen(command,cwd=cwd,env=process_env,stdout=output,stderr=subprocess.STDOUT,
                creationflags=subprocess.CREATE_NO_WINDOW|subprocess.DETACHED_PROCESS)
        item={"role":role,"pid":p.pid,"port":port,"log":str(log),"started_at":datetime.datetime.now(datetime.timezone.utc).isoformat()}
        state["processes"].append(item)
        (data/"owned-processes.json").write_text(json.dumps(state,indent=2),encoding="utf-8")
        return p,log
    reranker,_=spawn("reranker",[sys.executable,str(demo/"mock_reranker.py"),str(endpoints['reranker'])],data,env,endpoints['reranker'])
    children=[reranker]
    try:
        for i,r in enumerate(ROLES):
            local_id=IDS[i]
            relevant=IDS[1:] if i==0 else [local_id]
            pairs=[{"caller":IDS[0],"source":agent,"active_key_id":"k1",
                    "keys":{"k1":"JIUWEN_BR_PAIR_"+str(IDS.index(agent))}} for agent in relevant]
            descriptor={"schema_version":"1","system_key":"mobile-bank-jiuwen-java","local_service":local_id,
                "service_pairs":pairs,"outgoing_peers":{agent:agent for agent in IDS[1:]} if i==0 else {}}
            work=data/r; work.mkdir(exist_ok=True)
            deploy=work/"business-result-deployment.json"
            deploy.write_text(json.dumps(descriptor),encoding="utf-8")
            child_env=dict(env)
            child_env.update({"JIUWEN_BR_PAIR_"+str(IDS.index(agent)):secrets[agent] for agent in relevant})
            options=["--server.address=127.0.0.1","--server.port="+str(endpoints[r]),
                "--bank.business-result.enabled=true","--bank.business-result.projection-enabled=true",
                "--bank.business-terminal.enabled=true",
                "--openjiuwen.service.a2a.business-result.enabled=true",
                "--openjiuwen.service.a2a.business-result.sender-enabled="+str(i==0).lower(),
                "--openjiuwen.service.a2a.business-result.deployment-file="+str(deploy),
                "--openjiuwen.service.otel.enabled=true","--openjiuwen.service.otel.protocol=http",
                "--openjiuwen.service.otel.endpoint=http://127.0.0.1:"+str(endpoints['collectorHttp']),
                "--openjiuwen.service.otel.service-name="+local_id,
                "--openjiuwen.service.otel.logs.enabled=true",
                "--openjiuwen.service.otel.session-events.enabled="+str(i==0).lower()]
            if i==0:
                options+=["--openjiuwen.service.otel.session-events.input-turns.enabled=true",
                    "--openjiuwen.service.otel.session-events.input-turns.presentation-capture=true",
                    "--openjiuwen.service.otel.session-events.endpoint=http://127.0.0.1:"+str(endpoints['backend'])+"/api/v1/sessions/events",
                    "--openjiuwen.service.otel.session-events.producer=mobile-bank-jiuwen-java-e2e",
                    "--openjiuwen.service.otel.session-events.outbox-path="+str(data/"root-outbox.db")]
            p,log=spawn(r,["java","-Xms32m","-Xmx"+("384m" if i==0 else "192m"),
                "-XX:ActiveProcessorCount=2","-Dfile.encoding=UTF-8","-jar",str(jars[r])]+options,work,child_env,endpoints[r])
            children.append(p)
            deadline=time.monotonic()+args.startup_budget
            while time.monotonic()<deadline:
                if p.poll() is not None: raise RuntimeError("NATIVE_PROCESS_EXITED_"+r)
                if occupied(endpoints[r]) and "Started " in log.read_text(encoding="utf-8",errors="replace"): break
                time.sleep(1)
            else: raise RuntimeError("NATIVE_STARTUP_TIMEOUT_"+r)
            print(json.dumps({"role":r,"pid":p.pid,"port":endpoints[r],"started":True}),flush=True)
        print("SIX_NATIVE_SERVICES_RUNNING; no acceptance claim; only root session-events enabled")
    except BaseException:
        # Reap only this invocation's own processes; do not touch any shared port owner.
        for child in children:
            if child.poll() is None: child.terminate()
        raise

if __name__=="__main__":
    main()
