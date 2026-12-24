"""Review 25, DF projections. Only local frozen platform IO; no application/model calls."""
import argparse
import json
from pathlib import Path
import subprocess
import time
import traceback

import m13_runtime as rt
import m14_g1_df_sources as src
from m14_g1_df_sources import prepare
import m14_g2_delta as d
import run_m14_g1_fixed_pages as g
import run_m14_g2_006_and_clock as live
from m14_g1_cache import RELEASE, MANIFEST, redis, save
from m14_g2_contract import require, locked_candidate
from m13_runtime import sha256_file as sha


def scripts():
    modules=[src,d,d.b2,g,g.rt,g.chk,g.groups,g.cache,g.g1base,g.b3mod,g.lock,live]
    return {str(p.resolve()):sha(p) for p in [*(Path(m.__file__) for m in modules),g.UI_SCRIPT,Path(__file__)]}


def expected_rows(rows):
    active={}
    for r in rows:
        key=r["request"],r["metric"]
        require(r.get("replaces")==active.get(key,{}).get("event_id"),"broken predecessor")
        active[key]={k:v for k,v in r.items() if k not in ("replaces","prior")}
    return sorted(active.values(),key=lambda r:r["seq_no"])


class DFIO(live.LiveG2IO):
    proc=stream=None

    def configure_isolated_profile(self,extra):
        extra.update(OBS_REDIS_ENABLED="true",OBS_REDIS_DATABASE="0",OBS_REDIS_NAMESPACE="r3df-"+self.out_dir.name,
                     OBS_METRIC_CACHE_ENABLED="true",OBS_METRIC_CACHE_OP_TIMEOUT="PT3S",
                     SPRING_DATA_REDIS_HOST="127.0.0.1",SPRING_DATA_REDIS_PORT=str(self.redis_port))
        self.profile=extra
        root=self.out_dir/"redis"
        root.mkdir()
        self.stream=(self.out_dir/"redis.log").open("xb")
        cmd=[str(rt.REDIS_EXE),"--bind","127.0.0.1","--port",str(self.redis_port),"--save","",
             "--appendonly","no","--dir",str(root)]
        require(not rt.port_open(self.redis_port),"occupied Redis")
        self.proc=subprocess.Popen(cmd,cwd=root,env=rt.isolated_env(),stdout=self.stream,stderr=self.stream)
        self.audit["redis"]=dict(cmd=cmd,pid=self.proc.pid,start=rt.now_iso())
        for _ in range(50):
            require(self.proc.poll() is None,"early Redis exit")
            try:
                if redis(self.redis_port,"PING")=="PONG":
                    return
            except OSError:
                pass
            time.sleep(.2)
        raise TimeoutError("Redis readiness")

    def close_redis(self):
        try:
            if self.proc:
                early=self.proc.poll() is not None
                if not early:
                    self.proc.terminate()
                try:
                    self.proc.wait(timeout=10)
                except subprocess.TimeoutExpired:
                    self.proc.kill()
                    self.proc.wait(timeout=10)
                    raise
                self.audit["redis"].update(exit=self.proc.returncode,end=rt.now_iso())
                require(not early and self.proc.returncode in (0,1,-15),"Redis termination")
        finally:
            if self.stream:
                self.stream.close()

    def stop_live(self):
        if self.backend_cm:
            backend,self.backend_cm=self.backend_cm,None
            backend.__exit__(None,None,None)
        require(all(rt.wait_port_closed(p) for p in (self.http_port,self.mgmt_port,self.trend_port)),"live ports")

    def recover(self,tag):
        cm=rt.run_backend(RELEASE,self.out_dir,self.db_dir,tag,self.http_port,self.mgmt_port,
                          self.redis_port,self.prom_port,self.profile,tracked_manifest=MANIFEST,isolated=True)
        cm.__enter__()
        self.backend_cm=cm
        self.get_adm,self.post_adm,self.get_raw_adm,_=rt.api_login(self.http_port,*self.adm_cred)
        self.get_rd,self.post_rd,_,self.raw_post=rt.api_login(self.http_port,*self.rd_cred)

    def reconcile_effective(self,cold):
        require(cold["readOnlyCheck"] and cold["effectiveFacts"]==expected_rows(self.ev.confirmed),
                "effective identities, times, versions, amounts")
        require(cold["businessCounts"]==dict(metric_fact=len(cold["effectiveFacts"]),
                m1_receipt=len(self.seen),obs_trace=0),"persistent counts")

    def stats(self):
        require(self.proc.poll() is None,"Redis disappeared")
        text=redis(self.redis_port,"INFO","commandstats")
        return dict(at=rt.now_iso(),raw=text,reads={k.split("_",1)[1]:int(v.split(",")[0].split("=")[1])
                    for line in text.splitlines() if line.startswith(("cmdstat_get:","cmdstat_mget:","cmdstat_hget:"))
                    for k,v in [line.split(":",1)]})


def wire(rows):
    points=[d.b2.make_metric_row(r["producer"],r["seq_no"],r["event_id"],r["request"],r["amount"],
              {v:k for k,v in d.METRIC.items()}[r["metric"]],r["endNs"]//10**6,
              version=r["source_version"],replaces=r.get("replaces")) for r in rows]
    raw,witness=d.b2.serialize_and_presend_check(RELEASE,points)
    decoded=d.decode(raw)
    for row,r in zip(decoded,json.loads(raw)["resourceMetrics"],strict=True):
        attrs=r["scopeMetrics"][0]["metrics"][0]["sum"]["dataPoints"][0]["attributes"]
        tags={a["key"]:a["value"]["stringValue"] for a in attrs}
        if "obs.m1.replaces" in tags:
            row.update(replaces=tags["obs.m1.replaces"],prior=int(tags["obs.m1.prior"]))
    require(witness["pass"] and decoded==rows,"wire projection drift")
    return raw,witness


def preflight(group):
    plan,rejected=src.preflight(group)
    parts=[plan["first"],plan["update"],[plan["negativeControl"]]]
    if group=="chain":
        parts.extend([list(reversed(plan["update"])),[plan["changed"]],[plan["independent"]]])
    for part in parts:
        wire(part)
    active=expected_rows(plan["first"]+plan["update"])
    require(len(active)==(30 if group=="chain" else 42),"projected key count")
    require([sum(r["amount"] for r in active if r["request"]==m["key"] and r["metric"]!="REL-016")
             for m in plan["main"]]==src.TOTALS,"individual numerator")
    return plan,rejected


def transmit(io,label,rows,outcome="COMMITTED",reason=""):
    ev=io.ev
    producer,={r["producer"] for r in rows}
    raw,proof=wire(rows)
    with (io.out_dir/(label+".otlp.json")).open("xb") as f:
        f.write(raw)
    rec=dict(label=label,witness=proof,receipts=[],sentMs=d.now())
    ev.log["writes"].append(rec)
    code,body=d.b2.send_wire(io.http_port,io.tok_a if producer=="m1a" else io.tok_b,raw)
    rec.update(http=code,reply=json.loads(body),ackMs=d.now())
    reply=g.lock.envelope(code,body,label)
    require(reply["parsed"]==len(rows) and reply["accepted"]==(0 if reason else len(rows))
            and reply["quarantined"]==0,"explicit accepted count "+label)
    for row in rows:
        history=ev.lookup(producer,row["event_id"])
        fresh=[v for v in history if v["receipt_id"] not in io.seen]
        rec["receipts"].append(dict(key=row["event_id"],history=history))
        require(len(fresh)==1,"new receipt "+label)
        receipt,=fresh
        io.seen.add(receipt["receipt_id"])
        require(receipt["outcome"]==outcome and receipt["reason"]==reason and
                all(receipt[k]==row[k] for k in ("event_id","producer","point_no","seq_no","source_version")),
                "receipt outcome "+label)
        if outcome=="COMMITTED":
            g.lock.check_receipt(row,history)
            ev.confirmed.append(row)
            require(receipt["revision"]==len(ev.confirmed),"revision order")
        elif outcome=="DUPLICATE":
            require(history[0]["outcome"]=="COMMITTED" and receipt["digest"]==history[0]["digest"]
                    and receipt["revision"]==history[0]["revision"],"duplicate changed")
        elif reason=="POINT_CONFLICT":
            require(history[0]["digest"]!=receipt["digest"],"conflict without changed digest")
    return ev.state()


def expected(group,final):
    full=final or group=="cohort"
    chat=([5860,3633,9493,1186.625] if full else [3188,658,3846,480.75])+[8,8/60]
    known=group=="cohort" and final
    return {"chat":chat,"later":([0,0,0,0] if known else [None]*4)+[6,6/60],
            "union":([5860,3633,9493,9493/14] if known else [None]*4)+[14,8/60]}


def batch(io,plan,key,values,version,log,parts):
    w=plan["windows"][key]
    query=dict(w,metricIds=g.IDS)
    rec=dict(key=key,request=query,before=io.stats())
    log.append(rec)
    status,body=io.raw_post("metrics/query/batch",query)
    rec.update(http=status,body=body,after=io.stats())
    data=g.lock.envelope(status,body,key)
    require(rec["before"]["reads"]==rec["after"]["reads"],"ordinary cache read on fixed-only batch")
    require(body["meta"]["applied_systems"]==["m1-a"] and body["meta"]["catalog_version"]=="2026-12-12.1"
            and set(data)==set(g.IDS),"scope")
    for mid,value in zip(g.IDS,values,strict=True):
        item=data[mid]
        require(item["source"]==version and item["metricId"]==mid,"cross-version response")
        if value is None:
            require(item["status"]=="WAITING_SOURCE" and item["points"]==[] and not item.get("rangeSummary"),
                    "missing or mixed "+mid)
        else:
            summary=item["rangeSummary"]
            require(item["status"]==summary["dataStatus"]=="FRESH" and summary["state"]=="COMPLETE"
                    and summary["source"]==version and summary["value"]==value and
                    all(summary[k]==w[k] for k in ("systemKey","from","to")),"exact summary "+mid)
            if mid=="RUN-024":
                require(summary["sum"]==values[2] and summary["count"]==values[4],"cohort mismatch")
            buckets=["chat","later"] if key=="union" else [key]
            require([(p["timestamp"],p["value"]) for p in item["points"]]==
                    [(plan["windows"][b]["to"],parts[b][g.IDS.index(mid)]) for b in buckets],"bucket "+mid)
    return data


def checkpoint(io,plan,s,label,final):
    ev=io.ev
    state=ev.snapshot(src.END,src.END+130000,src.END)
    version="fixed-batch/online-r%d-g%d"%(state["revision"],state["generation"])
    rec=dict(label=label,state=state,source=version,hot=[],recovered=[])
    s["versions"].append(rec)
    values=expected(plan["group"],final)
    views,exps={},[]
    for key,vs in values.items():
        batch(io,plan,key,vs,version,rec["hot"],values)
        w=plan["windows"][key]
        views[key]=dict(user=list(io.rd_cred),window=w,checkReload=True)
        exps+=g.make_g1_exps(key,dict(zip(g.IDS,vs)),version,w,"m1-a",
                             dict(zip(g.IDS,["FRESH" if v is not None else "WAITING_SOURCE" for v in vs])))
    dest=io.out_dir/label
    dest.mkdir()
    dom=g.run_ui(RELEASE,dest/"g1.dom.json",views,io.http_port,io.ui_port)
    g.chk.check_ui_dom(dom,exps)
    for page in dom["results"]:
        for k in ("network","networkAfterReload"):
            matches=[n for n in page[k] if set(n["requestedMetricIds"] or [])>=set(g.IDS)]
            require(matches and all(len(n["items"])==6 and all(item["source"]==version for item in n["items"])
                                    for n in matches),"stale browser version")
    s["views"]+=len(exps)
    rec["afterUI"]=io.stats()
    require(ev.state()==state,"state drift during UI")
    io.stop_live()
    rec["cold"]=rt.cold_read_revocation_check(io.db_dir,io.tools_dir,effective=True)
    io.reconcile_effective(rec["cold"])
    io.recover("df-"+label)
    require(io.verify_catalog()==s["catalog"] and ev.state()==state,"recovery binding")
    for k,vs in values.items():
        data=batch(io,plan,k,vs,version,rec["recovered"],values)
        require(data==next(r["body"]["data"] for r in rec["hot"] if r["key"]==k),"cold restart drift")
    return state


def scenario(io,plan,s):
    io.get_rd,io.post_rd,_,io.raw_post=rt.api_login(io.http_port,*io.rd_cred)
    s["catalog"]=io.verify_catalog()
    io.seen=set()
    ev=io.ev=d.Evidence(io,plan["group"])
    ev.plan(plan["first"]+plan["update"])
    ev.control(dict(now=d.iso(src.END+130000)))
    first=transmit(io,"first",plan["first"])
    require(transmit(io,"negative",[plan["negativeControl"]],"REJECTED","INVALID_EVENT_INTERVAL")==first,
            "unaccepted control changed state")
    chain=plan["group"]=="chain"
    if chain:
        require(transmit(io,"independent",[plan["independent"]],"CONFLICT","BUSINESS_KEY_CONFLICT")==first,
                "independent direction changed state")
    else:
        ev.missing(plan["update"][0])
    ev.seal("m1b",0,src.END)
    ev.seal("m1a",len(ev.confirmed),src.END)
    a=checkpoint(io,plan,s,"main" if chain else "missing",False)
    b=transmit(io,"update",plan["update"])
    require(b["revision"]==a["revision"]+len(plan["update"]) and
            b["through_ms"]==(src.START if chain else src.MID),"reopened watermark")
    ev.seal("m1a",len(ev.confirmed),src.END)
    final=ev.snapshot(src.END,src.END+130000,src.END)
    if chain:
        update={v["event_id"]:v for v in plan["update"]}
        for passno in (1,2):
            replay=[update[k] for k in plan["replay"]]
            require(transmit(io,"reverse"+str(passno),replay,"DUPLICATE")==final,"replay changed state")
            batch(io,plan,"chat",expected("chain",True)["chat"],
                  "fixed-batch/online-r%d-g%d"%(final["revision"],final["generation"]),
                  s["responses"],expected("chain",True))
        require(transmit(io,"changed",[plan["changed"]],"CONFLICT","POINT_CONFLICT")==final,
                "conflicting payload changed state")
    require(checkpoint(io,plan,s,"titles" if chain else "complete",True)==final,"read version drift")
    io._seal_record("confirmed",dict(rows=ev.confirmed,receiptIds=sorted(io.seen)))


def execute(args,out,plan,s):
    cfg=live.G2RunConfig(g.lock.RELEASE,args.root_dir,out,args.port_base,cases=tuple(plan["cases"]))
    io=DFIO(RELEASE,MANIFEST)
    s.update(versions=[],responses=[],views=0,sections={})
    s["pass"]=False
    try:
        io.setup(out,cfg)
        scenario(io,plan,s)
        s.update(exitCode=0)
        s["pass"]=True
    finally:
        failures=[]
        for name,action in (("df-stop",io.stop_live),("redis-stop",io.close_redis)):
            try:
                if (io.ports and io.backend_cm is not None) or name=="redis-stop":
                    action()
            except Exception as exc:
                failures.append(dict(stage=name,error=type(exc).__name__))
        io.cleanup_and_finalize(s)
        s["cleanupErrors"].extend(failures)
        s["cold"]=s.get("coldReads",{}).get("db-g2",{})
        s["closed"]=s.get("portClosed",{})


def main():
    ap=argparse.ArgumentParser(allow_abbrev=False)
    ap.add_argument("--release-id",choices=[g.lock.RELEASE],required=True)
    ap.add_argument("--root-dir",type=Path,required=True)
    ap.add_argument("--out-dir",type=Path,required=True)
    ap.add_argument("--port-base",type=int,required=True)
    ap.add_argument("--group",choices=("chain","cohort"),action="append",required=True)
    ap.add_argument("--input-sha",required=True)
    args=ap.parse_args()
    if not __debug__ or len(args.group)!=1 or not 20300<=args.port_base<=20992 or args.out_dir.parent!=args.root_dir/"B":
        ap.error("single group, isolated ports, B/runId")
    group,=args.group
    out=g.validate_g1_run_paths(args.root_dir,args.out_dir)
    s=dict(group=group,runId=out.name,start=rt.now_iso(),scripts=scripts(),exitCode=1,cleanupErrors=[])
    try:
        s["candidate"]=locked_candidate(RELEASE,MANIFEST)
        plan,s["negative"]=preflight(group)
        save(out/"input.json",plan)
        s["inputSha256"]=sha(out/"input.json")
        require(s["inputSha256"]==args.input_sha,"plan drift")
        execute(args,out,plan,s)
        require(s["pass"] and not s["cleanupErrors"],"execution or cleanup")
    except Exception as exc:
        s.update(exitCode=1,failure=type(exc).__name__,trace=[(Path(t.filename).name,t.lineno,t.name)
                 for t in traceback.extract_tb(exc.__traceback__)])
        if isinstance(exc,g.chk.CheckerError):
            s["reason"]=str(exc)[:200]
    finally:
        try:
            require(locked_candidate(RELEASE,MANIFEST)==s["candidate"] and scripts()==s["scripts"]
                    and sha(out/"input.json")==args.input_sha,"post binding")
            s["postVerified"]=True
        except Exception as exc:
            s["cleanupErrors"].append(dict(stage="post-binding",error=type(exc).__name__))
        if s["cleanupErrors"]:
            s.update(exitCode=1,quarantined=True)
        save(out/"g1_summary.json",dict(s,end=rt.now_iso()))
        with (out/"g1.exit").open("x") as f:
            f.write(str(s["exitCode"]))
    return s["exitCode"]


if __name__=="__main__":
    raise SystemExit(main())
