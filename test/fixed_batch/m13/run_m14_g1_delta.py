"""Review 24, scoped G1 delta. Preflight locks raw inputs and exercises negative paths before each attempt."""
import argparse
import copy
import json
from pathlib import Path

import run_m14_g1_fixed_pages as g
import run_m14_g2_006_and_clock as online
import m14_g2_delta as delta
from m14_g2_contract import require
from m14_g1_cache import RELEASE, MANIFEST, save
from m13_runtime import sha256_file as sha

ROOT = Path("D:/m14obs/m14-r3-05-20261224-bg11-formulab/B/04-05-B-G1-1-formulab")
GROUPS = ("seconds",)
OFFSETS = [54,56,58,62,64,66,68,70,72]


def read(path):
    return json.loads(path.read_bytes())


def scripts():
    return {str(p.resolve()):sha(p) for p in [
        *(Path(mod.__file__) for mod in [g,g.rt,g.chk,g.groups,g.cache,g.g1base,g.b3mod,g.lock,online,delta,delta.b2]),
        g.COLD,g.UI_SCRIPT,Path(__file__)]}


def source():
    ref=g.groups.locked(ROOT/"input.json","55e8ba4a8d32d7cd7529f7c9c6d9943baeca10ce46a1d307259ceffa128deb13")
    obj=read(ROOT/"input.json")
    ledger=Path(obj["sources"][0]["path"])
    require(g.groups.locked(ledger,obj["sources"][0]["sha256"])==obj["sources"][0],"ledger drift")
    return obj,[ref,obj["sources"][0]]


def prepare(group):
    require(group=="seconds","unknown group")
    obj,refs=source()
    ds,=[d for d in obj["datasets"] if d["sk"]=="b3-nine"]
    turns=ds["turns"]
    require(read(Path(refs[1]["path"]))["b3-nine"]["turns"]==turns,"source turn mismatch")
    g.groups.nine(turns)
    start=delta.when(ds["from"])
    plan=[]
    for i,(turn,sec) in enumerate(zip(turns,OFFSETS,strict=True)):
        key=turn["turnId"]
        for kind,val in (("req",1),("input",turn["inputTokens"]),("output",turn["outputTokens"])):
            plan.append(delta.event("m1a",len(plan)+1,key+"-"+kind,start+sec*1000,kind,val,key))
    return dict(group=group,case="APP-TC-005",sources=refs,turns=turns,seconds=OFFSETS.copy(),rows=plan,
                window=g.groups.window("m1-a",ds["from"],ds["to"]))


def validate(group,plan):
    require(plan==prepare(group),"sealed source or plan difference")
    rows=plan["rows"]
    require(len(rows)==len({r["event_id"] for r in rows})==27 and
            [sum(r["amount"] for r in rows if r["metric"]==mid) for mid in ("RUN-011","RUN-012","REL-016")]
            ==[72,18,9],"directions")
    stamps=[r["endNs"] for r in rows if r["metric"]=="REL-016"]
    start=delta.when(plan["window"]["from"])*10**6
    require(len(set(stamps))==9 and [sum(start+i*60000000000<t<=start+(i+1)*60000000000 for t in stamps)
            for i in (0,1)]==[3,6],"per-second split")


def schedule(writes):
    times=[v["sentMs"] for v in writes]
    require(len(times)==9 and all(0<=w["ackMs"]-w["sentMs"] for w in writes) and
            all(z-a>=1000 for a,z in zip(times,times[1:])),"actual per-second dispatch")


def preflight(group):
    plan=prepare(group)
    validate(group,plan)
    rejected=[]
    def reject(name,call):
        try:
            call()
        except (ValueError,AssertionError) as exc:
            rejected.append({"name":name,"type":type(exc).__name__})
        else:
            raise RuntimeError("negative accepted: "+name)
    for name,mutate in {
        "same-second":lambda p:p["rows"][3].update(endNs=p["rows"][0]["endNs"]),
        "duplicate":lambda p:p["rows"][1].update(event_id=p["rows"][0]["event_id"]),
        "missing":lambda p:p["rows"].pop(),
        "scope":lambda p:p["window"].update(systemKey="other"),
        "failed-hidden":lambda p:p["turns"][7].update(terminalState="COMPLETED"),
        "no-model-as-failure":lambda p:p["turns"][8].update(terminalState="BUSINESS_FAILED"),
        "changed-usage":lambda p:p["rows"][-1].update(amount=1),
    }.items():
        alt=copy.deepcopy(plan)
        mutate(alt)
        reject(name,lambda:validate(group,alt))
    reject("simultaneous-sends",lambda:schedule([dict(sentMs=0,ackMs=1)]*9))
    return plan,rejected


def seconds(args,out,plan,s):
    cfg=online.G2RunConfig(g.lock.RELEASE,args.root_dir,out,args.port_base,cases=("APP-TC-005",))
    io=online.LiveG2IO(RELEASE,MANIFEST)
    s.update({"sections":{},"pass":False})
    try:
        io.setup(out,cfg)
        s["catalog"]=io.verify_catalog()
        ev=delta.Evidence(io,"APP-TC-005")
        ev.plan(plan["rows"])
        base=delta.now()+1500
        for n,offset in enumerate(plan["seconds"]):
            target=base+(offset-OFFSETS[0])*1000
            write=ev.send(plan["rows"][3*n:3*n+3],target=target)
            write["targetMs"]=target
        schedule(ev.log["writes"])
        end=delta.when(plan["window"]["to"])
        ev.control({"now":delta.iso(end+130000)})
        ev.seal("m1b",0,end)
        ev.seal("m1a",27,end)
        state=ev.snapshot(end,end+130000,end)
        expected=dict(zip(g.IDS,[72,18,90,10,9,.1]))
        readback=ev.query(end,g.IDS)
        s["responses"]=[readback]
        ev.finish()
        version="fixed-batch/online-r%d-g%d"%(state["revision"],state["generation"])
        for key,value in expected.items():
            r=readback["results"][key]
            m=r["rangeSummary"]
            require(r["status"]==m["dataStatus"]=="FRESH" and m["state"]=="COMPLETE"
                    and r["source"]==m["source"]==version and m["value"]==value
                    and len(r["points"])==1 and r["points"][0]["value"]==value
                    and all(m[k]==plan["window"][k] for k in ("from","to","systemKey")),"online value "+key)
        avg=readback["results"]["RUN-024"]["rangeSummary"]
        require(avg["sum"]==90 and avg["count"]==9,"online numerator/denominator")
        views={"seconds":dict(user=list(io.rd_cred),window=plan["window"],checkReload=True)}
        dom=g.run_ui(RELEASE,out/"g1.dom.json",views,io.http_port,io.ui_port)
        g.chk.check_ui_dom(dom,g.make_g1_exps("seconds",expected,version,plan["window"],"m1-a",dict.fromkeys(g.IDS,"FRESH")))
        require(io._exact_online_source()[0]==version,"revision drift")
        s["views"]=len(dom["results"])
        s["pass"]=True
    finally:
        io.cleanup_and_finalize(s)
        s["cold"]=s.get("coldReads",{}).get("db-g2",{})
        s["closed"]=s.get("portClosed",{})


def main():
    ap=argparse.ArgumentParser(allow_abbrev=False)
    ap.add_argument("--release-id",choices=[g.lock.RELEASE],required=True)
    ap.add_argument("--root-dir",type=Path,required=True)
    ap.add_argument("--out-dir",type=Path,required=True)
    ap.add_argument("--port-base",type=int,required=True)
    ap.add_argument("--group",choices=GROUPS,action="append",required=True)
    ap.add_argument("--input-sha",required=True)
    args=ap.parse_args()
    if (not __debug__ or len(args.group)!=1 or not 20300<=args.port_base<=20992
            or args.out_dir.parent!=args.root_dir/"B"):
        ap.error("one authorized group, B/runId, isolated ports required")
    group,=args.group
    out=g.validate_g1_run_paths(args.root_dir,args.out_dir)
    s=dict(group=group,runId=out.name,start=g.rt.now_iso(),scripts=scripts(),exitCode=1,cleanupErrors=[])
    try:
        s["candidate"]=g.lock.locked_candidate(RELEASE,MANIFEST)
        plan,s["negative"]=preflight(group)
        save(out/"input.json",plan)
        s["inputSha256"]=sha(out/"input.json")
        require(s["inputSha256"]==args.input_sha,"preflight binding")
        seconds(args,out,plan,s)
        require(not s["cleanupErrors"] and s.get("pass"),"group did not complete")
        s["exitCode"]=0
    except Exception as ex:
        import traceback
        s.update(failure=type(ex).__name__,trace=[(Path(t.filename).name,t.lineno,t.name)
                for t in traceback.extract_tb(ex.__traceback__)])
        if isinstance(ex,g.chk.CheckerError):
            s["reason"]=str(ex)[:180]
    finally:
        try:
            require(g.lock.locked_candidate(RELEASE,MANIFEST)==s["candidate"]
                    and scripts()==s["scripts"] and sha(out/"input.json")==args.input_sha,"post binding")
            s["postVerified"]=True
        except Exception as ex:
            s["cleanupErrors"].append(dict(stage="post",error=type(ex).__name__))
        if s["cleanupErrors"]:
            s.update(exitCode=1,quarantined=True)
        s["end"]=g.rt.now_iso()
        save(out/"g1_summary.json",s)
        (out/"g1.exit").write_text(str(s["exitCode"]),encoding="ascii")
    return s["exitCode"]


if __name__=="__main__":
    raise SystemExit(main())
