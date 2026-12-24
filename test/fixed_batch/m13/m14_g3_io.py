"""G3 loopback adapter. External operations are the only seams used in offline verification."""
import secrets
import subprocess as sp
import time
import urllib.parse as enc
import urllib.request as url
from urllib.error import HTTPError
from pathlib import Path

import run_m14_g2_006_and_clock as live
import m14_g3_inputs as src
from m14_g1_cache import RELEASE, MANIFEST
from m14_g2_contract import require
import m13_runtime as rt

COLD=Path(__file__).with_name("G3Read.java")


def exchange(port,path,token,raw=None,proto=False):
    headers={"Authorization":"Bearer "+token,"Content-Type":"application/x-protobuf" if proto else "application/json"}
    req=url.Request("http://127.0.0.1:"+str(port)+path,raw,headers)
    try:
        res=url.build_opener(url.ProxyHandler({})).open(req,timeout=20)
    except HTTPError as error:
        res=error
    with res:
        return res.status,res.read()


def cold_lines(db,online):
    return sp.check_output([rt.JAVA_EXE,"-Duser.timezone=Asia/Shanghai","-cp",str(rt.h2_jar()),str(COLD),
                           str(db.with_name("observability")),"online" if online else "native"],
                           cwd=db.parent,env=rt.isolated_env(),timeout=90,text=True).splitlines()


class Adapter(live.LiveG2IO):
    collector=None
    stream=None

    def __init__(self,out,plan,port,report):
        super().__init__(RELEASE,MANIFEST)
        self.dir=out
        self.plan=plan
        self.s=report
        self.port=port
        self.online=plan["group"] not in ("duration","cumulative")
        self.edges={p:secrets.token_hex(32) for p in plan["roles"]}
        self.s["runtime"]=self.audit

    def init_profile(self):
        require(self.prom_port==self.port+4 and 20300<=self.port<=20991,"unbound Prometheus port")
        return {"observability.metrics.prometheus.base-url":f"http://127.0.0.1:{self.prom_port}",
                "observability.metrics.query-source":"sql","OBS_METRIC_QUERY_SOURCE":"sql",
                "OBS_REDIS_HOST":"127.0.0.1","OBS_REDIS_PORT":str(self.port+2),
                "spring.data.redis.host":"127.0.0.1","spring.data.redis.port":str(self.port+2)}

    def validate_env(self,env):
        expected=self.init_profile()
        require(all(env.get(k)==v for k,v in expected.items()) and
                env.get("OBS_PROMETHEUS_URL")==expected["observability.metrics.prometheus.base-url"]
                and env.get("OBS_METRIC_QUERY_SOURCE","sql")=="sql","final metric overrides")
        for key in env:
            normalized=key.lower().replace("_","").replace(".","").replace("-","")
            require(normalized not in ("springapplicationjson","javatooloptions","jdkjavaoptions",
                    "springconfiglocation","springconfigadditionallocation"),"indirect override")
            require(normalized not in ("springdataredisurl","springredisurl","springdataredisclusternodes",
                                       "springdataredissentinelnodes"),"indirect Redis override")
            if normalized in ("observabilitymetricsprometheusbaseurl","observabilitymetricsquerysource",
                              "springdataredishost","springdataredisport","obsredishost","obsredisport"):
                require(key in expected,"ambiguous metric override")
        self.s.setdefault("validatedProfiles",[]).append(expected)

    def configure_isolated_profile(self,extra):
        extra.update(self.init_profile())
        if not self.online:
            binding,=[s for s in extra["OBS_INGEST_WRITERS"].split(",") if s.endswith(":m1-a:m1a")]
            extra["OBS_INGEST_WRITERS"]=binding
            extra["observability.m1.producers"]="m1a"
            extra["SPRING_PROFILES_ACTIVE"]="m1-committed"
            extra["observability.metrics.fixed-batch.enabled"]="false"
        self.scrape=extra["OBS_TREND_CREDENTIAL"]
        require([s.split(":")[2] for s in extra["OBS_INGEST_WRITERS"].split(",")]==self.plan["roles"],"binding roles")
        self.s["roles"]=self.plan["roles"]

    def start(self):
        ports=list(range(self.port,self.port+9))
        require(not any(rt.port_open(p) for p in ports),"port occupied")
        cfg=live.G2RunConfig(live.contract.RELEASE,self.dir.parent.parent,self.dir,self.port,cases=("G3",))
        self.setup(self.dir,cfg)
        _,_,self.admin,_=rt.api_login(self.http_port,*self.adm_cred)
        _,_,_,self.reader=rt.api_login(self.http_port,*self.rd_cred)
        self.s["catalog"]=self.verify_catalog()
        if not any(b["route"]=="collector" for b in self.plan["batches"]):
            return
        config=(RELEASE/"config/config-m1-committed.yaml").read_text(encoding="utf8")
        for old,offset,n in [(19870,5,1),(19871,6,1),(19874,8,1),(19860,0,2)]:
            require(config.count(str(old))==n,"collector endpoint")
            config=config.replace(str(old),str(self.port+offset))
        require(config.count("retry_on_failure:")==2 and config.count("enabled: false")==4,"collector retry")
        path=self.dir/"collector.yaml"
        with path.open("x",encoding="utf8") as f:
            f.write(config)
        env=dict(rt.isolated_env(),EDGE_A=self.edges["m1a"],EDGE_B=self.edges["m1b"],
                 WRITER_A=self.tok_a,WRITER_B=self.tok_b)
        cmd=[str(RELEASE/"tools/collector.exe"),"--config",str(path)]
        self.stream=(self.dir/"collector.log").open("xb")
        self.collector=sp.Popen(cmd,cwd=self.dir,env=env,stdout=self.stream,stderr=self.stream)
        self.s["collector"]=dict(cmd=cmd,pid=self.collector.pid,sha256=rt.sha256_file(path),start=rt.now_iso())
        for _ in range(60):
            require(self.collector.poll() is None,"collector startup")
            if all(rt.port_open(self.port+k) for k in [5,6,8]):
                return
            time.sleep(.25)
        raise TimeoutError("collector")

    def send(self,b,raw):
        writer,={p["producer"] for p in b["points"]}
        port=self.port
        token=self.tok_a if writer=="m1a" else self.tok_b
        if b["route"]=="collector":
            require(self.collector.poll() is None,"collector stopped")
            token=self.edges[writer]
            port+=5 if writer=="m1a" else 6
        if b["id"].startswith("auth-"):
            token=secrets.token_hex(32)
        return exchange(port,"/v1/metrics",token,raw,b["encoding"]=="proto")

    def lookup(self,p,last,wait):
        path="admin/m1/receipts?"+enc.urlencode(dict(system="m1-a",producer=p["producer"],event=p["event"]))
        for _ in range(30 if wait else 1):
            status,res=self.admin(path)
            require(status==200 and isinstance(res,dict) and set(res)=={"data"} and isinstance(res["data"],list),"receipt envelope")
            if len(res["data"])!=last or not wait:
                return res["data"]
            time.sleep(.1)
        raise TimeoutError("platform receipt")

    def finish(self,verify_before=None):
        errors=self.s["cleanupErrors"]
        def attempt(label,fn):
            try:
                return fn()
            except Exception as exc:
                errors.append(dict(stage=label,type=type(exc).__name__))
        def stop():
            early=self.collector.poll() is not None
            if not early:
                self.collector.terminate()
            try:
                self.collector.wait(timeout=10)
            except sp.TimeoutExpired:
                self.collector.kill()
                self.collector.wait(timeout=10)
                raise
            self.s["collector"].update(exit=self.collector.returncode,end=rt.now_iso())
            require(not early and self.collector.returncode in (0,1,-15),"collector exit")
        if self.prom_proc or self.prom_log:
            attempt("prometheus",self._stop_prom)
        if self.collector:
            attempt("collector",stop)
        if self.stream:
            attempt("collector-log",self.stream.close)
        if self.backend_cm:
            attempt("backend",lambda:self.backend_cm.__exit__(None,None,None))
        if self.credential and self.credential.exists():
            attempt("credential",lambda:self.credential.write_bytes(b""))
        if not self.db_dir:
            return
        self.s["closed"]={p:attempt("port",lambda:rt.wait_port_closed(p)) for p in range(self.port,self.port+9)}
        db=self.db_dir/"data/observability.mv.db"
        files=list(self.dir.rglob("*.mv.db"))
        if not all(self.s["closed"].values()):
            errors.append(dict(stage="open ports"))
        if not files and not self.owned_users:
            return
        if (files!=[db] or not db.resolve().is_relative_to(self.dir.resolve())
                or not all(self.s["closed"][p] for p in (self.port,self.port+1,self.port+7))):
            errors.append(dict(stage="unsafe database inventory"))
            return
        def revoke():
            r=rt.safe_revoke_owned_users(RELEASE,self.db_dir,self.owned_users,allowed_root=self.dir)
            self.s["revoked"]=r
            require(all(r[k]==0 for k in ("enabledUsers","testRoles","systemScopes")),"revocation")
        def cold(key):
            lines=cold_lines(db,self.online)
            self.s[key]=dict(path=db.as_posix(),sha256=rt.sha256_file(db),rows=lines)
            header,=[line.split("|") for line in lines if line.startswith("M|")]
            require(len(header)==6 and all(x.isdigit() for x in header[1:]),"cold header")
            if key=="cold":
                require(header[3:]==["0","0","0"],"cold revocation")
        # Still revoke on a failed first read. Never infer earlier rows from a later checkpoint.
        attempt("pre-cold",lambda:cold("beforeRevoke"))
        if verify_before and "beforeRevoke" in self.s:
            attempt("pre-reconcile",lambda:verify_before(self.s["beforeRevoke"]))
        attempt("revoke",revoke)
        attempt("cold",lambda:cold("cold"))
        def business(key):
            return sorted("|".join(line.split("|")[:3]) if line.startswith("M|") else line
                          for line in self.s[key]["rows"])
        if "beforeRevoke" in self.s and "cold" in self.s:
            self.s["businessStable"]=business("beforeRevoke")==business("cold")
            if not self.s["businessStable"]:
                errors.append(dict(stage="cold-business-drift"))
