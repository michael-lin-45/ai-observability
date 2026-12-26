"""G3 per-key driver. Offline tests call main with the same transport adapter and external I/O doubles."""
import argparse
import base64
import collections
import contextlib
import datetime as dt
import json
import math
from pathlib import Path
import re
import traceback
import sys
import run_m14_g3_edge as edge

import m14_g3_inputs as src
import m14_g3_io as io
from m14_g1_cache import RELEASE, MANIFEST, save
import m14_g2_contract as lock
from m14_g2_contract import require
import m14_g2_delta as d
import m13_runtime as rt
import m13_checkers as chk
from response_boundaries import classify


def guard(raw,b,codec,root):
    check,keys=src.encode(b["points"],b["encoding"],codec)
    path=root/(b["id"]+".wire")
    require(keys==b["mapping"] and raw==check==path.read_bytes() and
            src.digest(raw)==b["wireSha"]==rt.sha256_file(path),"sealed bytes or mapping")
    negative=any(p["reason"] for p in b["points"])
    mode="receiver_negative_control" if negative else "positive_presend_guard"
    record=dict(mode=mode,claimAppPresendPass=False,witnessPresent=bool(keys),witnessPassed=raw==check,
                checkedBeforeSend=True,firstDiskMappingPresent=path.is_file() and rt.sha256_file(path)==b["wireSha"],
                file=path.name,wireSha=b["wireSha"],points=keys,at=d.now())
    return record


def response(codec,code,raw,b):
    if b["id"].startswith("auth-"):
        require(code==401,"strict auth rejection")
        return "unauthorized"
    require(code==200,"transport HTTP")
    body=json.loads(codec.call("read",base64.b64encode(raw)) if b["encoding"]=="proto" else raw)
    require(type(body) is dict,"malformed response")
    reasons=[p["reason"] for p in b["points"]]
    rejected=sum(bool(x) and x!="EMPTY" for x in reasons)
    if b["route"]=="direct" and b["encoding"]=="json":
        data=lock.envelope(code,body,"metrics")
        require(all(type(data.get(k)) is int for k in ("accepted","parsed","quarantined")) and
                (data["parsed"],data["accepted"],data["quarantined"])==(len(reasons),len(reasons)-rejected,0),
                "business counts")
    else:
        require(set(body)<= {"partialSuccess"} and isinstance(body.get("partialSuccess",{}),dict),"OTLP envelope")
        partial=body.get("partialSuccess",{})
        count=partial.get("rejectedDataPoints","0")
        require(set(partial)<= {"rejectedDataPoints","errorMessage"} and type(count) in (str,int)
                and str(count).isdigit() and type(partial.get("errorMessage","")) is str,"partial response")
        require(int(count)==(0 if b["route"]=="collector" else rejected),"partial rejection count")
        if not int(count) and not partial.get("errorMessage"):
            return "unkeyed"
    return classify(code,src.canonical(body))


def check_history(p,prior,history,repeat):
    denied=p["reason"]=="HTTP_401"
    require(len(history)==len(prior)+int(not denied) and history[:len(prior)]==prior,"receipt history")
    if denied:
        require(history==[],"unauthorized receipt")
        return None
    row=history[-1]
    want=dict(producer=p["producer"],event_id=p["event"],seq_no=p["seq"],point_no=p["ordinal"],source_version=p["version"])
    require(all(type(row.get(k))==type(v) and row[k]==v for k,v in want.items()),"receipt identity")
    outcome=("CONFLICT" if p["reason"]=="POINT_CONFLICT" else "REJECTED") if p["reason"] else (
            "DUPLICATE" if repeat else "COMMITTED")
    require(row.get("outcome")==outcome and row.get("reason")==p["reason"] and "digest" in row
            and type(row.get("revision")) is int and type(row.get("receipt_id")) is int
            and row["receipt_id"]>0,"receipt outcome "+p["logical"])
    if outcome=="COMMITTED":
        lock.check_receipt(want,history)
    elif outcome in ("DUPLICATE","CONFLICT"):
        require(prior and prior[0]["outcome"]=="COMMITTED" and re.fullmatch("[0-9a-f]{64}",row["digest"])
                and (prior[0]["digest"]==row["digest"])==(outcome=="DUPLICATE"),"prior digest")
        if outcome=="DUPLICATE":
            require(row["revision"]==prior[0]["revision"],"replay revision")
    return row


def delivery(adapter,plan,report,codec,files):
    history={}
    receipts={}
    revision=0
    for b in plan["batches"]:
        raw=(files/(b["id"]+".wire")).read_bytes()
        proof=guard(raw,b,codec,files)
        require(proof.get("witnessPresent") and proof.get("witnessPassed") and proof.get("checkedBeforeSend")
                and proof.get("firstDiskMappingPresent") and not proof.get("claimAppPresendPass"),"guard fields")
        chk.check_presend_witness(proof)
        save(files/(b["id"]+".witness.json"),proof)
        require(json.loads((files/(b["id"]+".witness.json")).read_bytes())==proof,"lost witness")
        record=dict(batch=b["id"],mode=proof["mode"],wire=src.digest(raw),sent=d.now(),attempt=1,observed=[])
        report["delivery"].append(record)
        code,body=adapter.send(b,raw)
        record.update(http=code,ack=d.now(),responseSha=src.digest(body))
        if code==200:
            with (files/(b["id"]+".reply")).open("xb") as f:
                f.write(body)
        record["protocol"]=response(codec,code,body,b)
        if not adapter.online:
            continue
        for p in b["points"]:
            key=p["producer"],p["event"]
            prior=history.get(key,[])
            actual=adapter.lookup(p,len(prior),b["route"]=="collector")
            obs=dict(logicalKey=p["logical"],history=actual)
            record["observed"].append(obs)
            row=check_history(p,prior,actual,b["repeat"])
            if row is None:
                continue
            obs.update(transportKey=row["event_id"],receiptOutcome=row["outcome"])
            require(row["receipt_id"] not in receipts,"receipt reused")
            receipts[row["receipt_id"]]=row
            if row["outcome"]=="COMMITTED":
                revision+=1
                require(row["revision"]==revision,"commit revision gap")
            elif row["outcome"]!="DUPLICATE":
                require(row["revision"]==revision,"refusal revised")
            history[key]=actual
        if not b["id"].startswith("auth-"):
            chk.check_logical_key_mapping([p["logical"] for p in b["points"]],record["observed"],len(b["points"]))
        state=adapter.get_adm("admin/m1/state?system=m1-a")
        record["state"]=state
        require(type(state.get("revision")) is int and state["revision"]==revision,"post-delivery revision")
    for trace in plan["traces"]:
        raw=(files/(trace["batch"]+".traces")).read_bytes()
        checked=src.trace_guard(plan,trace,raw)
        rm,=json.loads(raw)["resourceSpans"]
        tags=src.attrs(rm["resource"]["attributes"])
        require(src.digest(raw)==trace["wireSha"] and tags["producer.id"]==tags["service.name"]==trace["producer"]
                and rm["scopeSpans"][0]["spans"]==trace["spans"],"trace wire")
        witness=dict(mode="positive_presend_guard",witnessPresent=True,witnessPassed=bool(checked),checked=checked,
                     checkedBeforeSend=True,firstDiskMappingPresent=rt.sha256_file(files/(trace["batch"]+".traces"))==trace["wireSha"],
                     wireSha=trace["wireSha"],claimAppPresendPass=False)
        chk.check_presend_witness(witness)
        save(files/(trace["batch"]+".span-witness.json"),witness)
        require(json.loads((files/(trace["batch"]+".span-witness.json")).read_bytes())==witness,"lost span witness")
        code,res=io.exchange(adapter.port,"/v1/traces",adapter.tok_a if trace["producer"]=="m1a" else adapter.tok_b,raw)
        data=lock.envelope(code,res,"trace")
        report.setdefault("traceReplies",[]).append(dict(batch=trace["batch"],http=code,sha=src.digest(res),data=data))
        require(all(type(data[k]) is int for k in ("parsed","failed","quarantined")) and
                data["parsed"]==len(trace["spans"]) and data["failed"]==data["quarantined"]==0 and data["partial"] is False,
                "trace ingestion")
    return receipts


def legal(plan):
    return [p for b in plan["batches"] if not b["repeat"] for p in b["points"] if not p["reason"]]


def signals(plan):
    values=collections.defaultdict(list)
    for p in legal(plan):
        values[p["metric"]].append(p)
    return values


def sql_points(adapter,s,mid,at,expected):
    stamp=d.iso(at)
    q=dict(systemKey="m1-a",metricIds=[mid],step="5m",**{"from":stamp,"to":stamp})
    status,body=adapter.reader("metrics/query/batch",q)
    s["queries"].append(dict(request=q,http=status,body=body))
    data=lock.envelope(status,body,"sql")
    require(set(data)=={mid} and body["meta"]["applied_systems"]==["m1-a"] and
            body["meta"]["catalog_version"]=="2026-12-12.1","SQL scope")
    row=data[mid]
    require(row["metricId"]==mid and row["source"]=="sql" and
            row["status"] in (("FRESH","STALE") if expected else ("NO_DATA",)) and
            len(row["points"])==len(expected),"SQL population")
    actual={}
    for pt in row["points"]:
        model=pt["tags"]["model"]
        require(model not in actual and dt.datetime.fromisoformat(pt["timestamp"])==dt.datetime.fromisoformat(stamp)
                and pt["systemKey"]=="m1-a","SQL series")
        actual[model]=(pt["value"],pt.get("count"),pt.get("sum"))
    require(actual==expected,"SQL operands")


def readback(adapter,plan,s):
    groups=signals(plan)
    token=plan["group"]
    if adapter.online:
        end=((max(p["at"] for p in legal(plan))-1)//300000+1)*300000
        adapter.post_adm("admin/m1/test/control",{"now":d.iso(end+130000)})
        s["seals"]=[]
        for producer in plan["roles"]:
            count=sum(p["producer"]==producer for p in legal(plan))
            q=dict(system="m1-a",producer=producer,last=count,through=d.iso(end))
            ok=adapter.post_adm("admin/m1/seal",q)
            s["seals"].append(dict(q,ok=ok))
            require(ok is True,"seal gap")
        state=s["state"]=adapter.get_adm("admin/m1/state?system=m1-a")
        require(state["through_ms"]==end and state["revision"]==len(legal(plan)),"closed watermark")
        version="fixed-batch/online-r%d-g%d"%(state["revision"],state["generation"])
        for w in sorted({((p["at"]-1)//300000+1)*300000 for p in legal(plan)}):
            totals={mid:sum(r["value"] for r in rows if w-300000<r["at"]<=w) for mid,rows in groups.items()
                    if mid!="RUN-005" and any(w-300000<r["at"]<=w for r in rows)}
            if totals:
                request=dict(systemKey="m1-a",metricIds=list(totals),step="5m",**{"from":d.iso(w-300000),"to":d.iso(w)})
                status,body=adapter.reader("metrics/query/batch",request)
                s["queries"].append(dict(request=request,http=status,body=body))
                result=lock.envelope(status,body,"query")
                require(body["meta"]["applied_systems"]==["m1-a"] and body["meta"]["catalog_version"]=="2026-12-12.1"
                        and set(result)==set(totals),"reader scope")
                for mid,value in totals.items():
                    row=result[mid]
                    summary=row["rangeSummary"]
                    require(row["metricId"]==mid and row["source"]==summary["source"]==version
                            and row["status"]==summary["dataStatus"]=="FRESH" and summary["state"]=="COMPLETE"
                            and summary["value"]==value and all(summary[k]==request[k] for k in ("systemKey","from","to"))
                            and [(pt["timestamp"],pt["value"]) for pt in row["points"]]==[(request["to"],value)],
                            "authorized value "+mid)
    if token=="cumulative":
        # First unknown sample, recovery, out-of-order neighbours, gap, new baseline and next increment.
        for sec,want in [(5,{"trusted":8,"restart":4}), (6,{"trusted":8,"restart":4,"unknown":3}),
                         (12,{"trusted":8,"restart":4,"unknown":3,"late":10,"gap":2}),
                         (614,{}),(615,{}),(616,{"gap":3})]:
            sql_points(adapter,s,"RUN-011",plan["base"]+sec*1000,{k:(v,None,None) for k,v in want.items()})
    if "RUN-005" in groups:
        if token=="duration":
            for end in (600,800):
                sql_points(adapter,s,"RUN-005",plan["base"]+end,{"cumulative":(2500/3,3,2500)})
            expected={k:(2500/3,3,2500) for k in ("delta","cumulative")}
        else:
            models=collections.defaultdict(list)
            for p in groups["RUN-005"]:
                models[p["options"].get("model","demo")].append(p["value"])
            expected={k:(sum(v)/len(v),len(v),sum(v)) for k,v in models.items()}
        sql_points(adapter,s,"RUN-005",max(p["at"] for b in plan["batches"] for p in b["points"]),expected)
    if token!="sampling":
        status,raw=io.exchange(adapter.trend_port,"/metrics",adapter.scrape)
        s["trend"]=dict(http=status,at=d.now(),raw=raw.decode())
        require(status==200,"rule input HTTP")
        check_trend(plan,s["trend"]["raw"])

def check_trend(plan,raw):
    points={}
    window=collections.defaultdict(list)
    for line in raw.splitlines():
        m=re.fullmatch(r'(workbuddy_committed_points|workbuddy_committed_window)\{(.*)\} (\S+)',line)
        require(m,"invalid committed input")
        tags=dict(re.findall(r'(\w+)="([^"]*)"',m[2]))
        require(tags["system_key"]=="m1-a" and math.isfinite(float(m[3])),"trend scope or value")
        mid=tags["metric_id"]
        if m[1].endswith("points"):
            require(mid not in points,"duplicate cardinality")
            points[mid]=float(m[3])
        else:
            require(tags["window"]=="5m","rule window")
            window[mid,tags["statistic"]].append(float(m[3]))
    if plan["group"]=="cumulative":
        require(points=={"RUN-011":2} and dict(window)=={("RUN-011","value"):[3]},"recovery increment")
        return
    groups=signals(plan)
    require(points=={mid:len(rows) for mid,rows in groups.items()},"unexplained committed points")
    require({mid for mid,_ in window}==set(groups),"unexpected rule inputs")
    for mid,rows in groups.items():
        if mid=="RUN-005":
            count,total=(6,5000) if plan["group"]=="duration" else (len(rows),sum(p["value"] for p in rows))
            require(sum(window[mid,"count"])==count and sum(window[mid,"sum"])==total,"timer operands")
            if plan["group"] in ("duration","paths"):
                require(sorted(window[mid,"count"])==[3,3] and sorted(window[mid,"sum"])==[2500,2500]
                        and all(math.isclose(v,2500/3) for v in window[mid,"value"]) and len(window[mid,"value"])==2,
                        "timer population")
        else:
            require(window[mid,"value"] and sum(window[mid,"value"])==sum(p["value"] for p in rows),
                    "trend amount "+mid)


def cold_check(plan,report,receipts):
    lines=report["cold"]["rows"]
    def rows(label):
        return [v.split("|")[1:] for v in lines if v.startswith(label+"|")]
    header,=rows("M")
    facts=rows("F")
    require(int(header[0])==0 and len(facts)==int(header[1])==len(legal(plan)),"legacy/fact delta")
    require(len({x[9] for x in facts})==len(facts),"physical duplicate")
    actual=[]
    for key,r in receipts.items():
        actual.append(["null" if r[k] is None else str(r[k]) for k in
                       ("receipt_id","producer","event_id","point_no","source_version","seq_no","outcome","reason","revision","digest")])
    require(sorted(rows("P"))==sorted(actual),"durable receipt mismatch")
    rejects=collections.Counter((plan["domain"],src.payload(p)["scopeMetrics"][0]["metrics"][0]["name"],p["reason"])
        for b in plan["batches"] for p in b["points"] if p["reason"] not in ("","EMPTY","HTTP_401"))
    require(sorted(rows("R"))==sorted([*k,str(n)] for k,n in rejects.items()),"rejection ledger")
    expected_spans=[["m1-a",p["traceId"],p["spanId"],p.get("parentSpanId") or ""] for t in plan["traces"] for p in t["spans"]]
    observed=[[system,trace,span,parent if parent!="null" else ""] for system,trace,span,parent in rows("S")]
    require(sorted(observed)==sorted(expected_spans),"trace or parent mismatch")
    online=plan["group"] not in ("duration","cumulative")
    for p in legal(plan):
        if online:
            f,=[f for f in facts if f[11:]==[p["producer"],p["event"],p["request"],"0"]]
            require(f[9]==next(r["digest"] for r in receipts.values() if r["outcome"]=="COMMITTED"
                    and (r["producer"],r["event_id"])==(p["producer"],p["event"])),"receipt/fact digest")
        else:
            f,=[f for f in facts if int(f[2])==p["at"] and json.loads(f[8]).get("model")==p["options"]["model"]]
        require(f[0:2]==["m1-a",p["metric"]] and int(f[2])==p["at"] and
                f[10]==("CUMULATIVE" if p["options"].get("cumulative") else "DELTA"),"persisted identity")
        if p["kind"]=="ms":
            count=p["options"].get("count",1)
            bins=p["options"].get("bins",[1,0] if p["value"]<=1000 else [0,1])
            require(float(f[4])==count and float(f[5])==p["value"] and float(f[3])==p["value"]/count
                    and json.loads(f[6])==bins and sum(bins)==count
                    and json.loads(f[7])==p["options"].get("bounds",[1000]),"normalized timer")
            if plan["group"]=="duration" and p["event"] in ("cum2","cum3","delta2"):
                require(bins[7]==1 and bins[8]==int(p["event"]!="delta2") and
                        bins[6]==int(p["event"]!="delta2") and len(bins)==14,"inclusive 1000 ms")
        else:
            require(float(f[3])==p["value"],"persisted amount")
    if plan["group"]=="sampling":
        for group,keep in enumerate((200,20,0)):
            subset=[p for p in legal(plan) if p["event"].startswith(f"s{group}-")]
            require(sorted(p["logical"] for p in subset)==plan["members"] and len({p["request"] for p in subset})==200
                    and len({p["options"]["trace"] for p in subset if p["options"]["trace"]})==keep,"cohort mapping")
    if plan["group"]=="cumulative":
        require(any(r[2]=="CUMULATIVE_DECREASE" and int(r[3])==1 for r in rows("R")),"same-generation decrease")
    report["reconciled"]=dict(facts=len(facts),receipts=len(receipts),spans=len(observed),legacy=int(header[0]))


def scripts():
    files=[Path(m.__file__) for m in (edge,src,io,rt,chk,d,lock,src.b2,src.vectors,src.sampling_vectors,
              src.g.groups,src.g.cache,src.g,io.live)]
    return {p.name:rt.sha256_file(p) for p in files+[Path(__file__),Path(edge.observe.__file__),edge.observe.PAGE,
            io.COLD,src.CODEC,src.HERE.parent/"response_boundaries.py"]}


def main(argv=None,*,offline=None):
    ap=argparse.ArgumentParser(allow_abbrev=False)
    ap.add_argument("--root-dir",type=Path,required=True)
    ap.add_argument("--out-dir",type=Path,required=True)
    ap.add_argument("--group",action="append",choices=src.GROUPS+edge.CASES,required=True)
    ap.add_argument("--first",choices=["direct","collector","direct-proto","collector-proto"],default="direct")
    ap.add_argument("--port-base",type=int,required=True)
    ap.add_argument("--release-id",choices=[lock.RELEASE],required=True)
    ap.add_argument("--base-ms",type=int,required=True)
    ap.add_argument("--mode",choices=["offline","live"],required=True)
    args=ap.parse_args(argv)
    group=args.group[0]
    delta=group in edge.CASES
    if delta and (args.first!="collector" or not 20700<=args.port_base<=20981):
        ap.error("G3 edge requires an isolated Collector port and Collector first")
    root=args.root_dir
    if (not __debug__ or len(args.group)!=1 or not 20300<=args.port_base<=20991 or
            args.out_dir.parent!=root/("A" if offline else "C") or (args.mode=="offline")!=(offline is not None)):
        ap.error("exclusive root, single group, isolation mode")
    out=src.g.validate_g1_run_paths(root,args.out_dir)
    report=dict(group=group,mode=args.mode,caseRun=out.name,scripts=scripts(),start=rt.now_iso(),
                delivery=[],queries=[],cleanupErrors=[],exitCode=1)
    adapter=None
    ledger=None
    try:
        report["candidate"]=lock.locked_candidate(RELEASE,MANIFEST)
        plan=edge.book(group,args.base_ms) if delta else src.book(group,args.base_ms,args.first)
        if delta:
            require(len({(p["at"]-1)//300000 for b in plan["batches"] for p in b["points"]})==1,"edge window split")
        if not offline:
            if group=="sampling":
                require(args.base_ms%300000<278000,"sampling cohort crosses a bucket")
            elif group in ("app","four","paths"):
                require(args.base_ms%300000<290000,"split request/usage window")
            require(abs(args.base_ms+(610000 if group=="sampling" else 616000 if group=="cumulative" else 10000)-d.now())<30000,
                    "stale anchor")
        conduit=contextlib.nullcontext(offline.codec) if offline else src.Codec(out)
        with conduit as codec:
            ledger=report["inputSha"]=(edge.freeze if delta else src.freeze)(plan,codec,out)
            if offline:
                offline.bind(json.loads((out/"book.json").read_bytes()),out,codec)
            require(rt.sha256_file(out/"book.json")==ledger and json.loads((out/"book.json").read_bytes())==plan,
                    "book drift")
            adapter=io.Adapter(out,plan,args.port_base,report)
            adapter.start()
            if delta:
                plan,receipts=edge.execute(sys.modules[__name__],adapter,plan,report,codec,out)
            else:
                receipts=delivery(adapter,plan,report,codec,out)
                readback(adapter,plan,report)
            # MetricRejectionLedger stores pending counts on a 30-second fixed delay.
            if any(p["reason"] not in ("","EMPTY","HTTP_401") for b in plan["batches"] for p in b["points"]):
                report["flushWaitStart"]=rt.now_iso()
                io.time.sleep(35)
                report["flushWaitEnd"]=rt.now_iso()
        report["exitCode"]=0
    except Exception as exc:
        fail(report,exc)
    finally:
        if adapter:
            try:
                def verify_before(snapshot):
                    check=dict(cold=snapshot)
                    cold_check(plan,check,receipts)
                    report["beforeReconciled"]=check["reconciled"]
                adapter.finish(verify_before if delta and report["exitCode"]==0 else None)
                if report["exitCode"]==0:
                    require(not report["cleanupErrors"],"cleanup")
                    cold_check(plan,report,receipts)
                    if delta:
                        report["rejectionLog"]=edge.audit_log(out/"g2-live.log",report)
            except Exception as exc:
                fail(report,exc)
        try:
            require(lock.locked_candidate(RELEASE,MANIFEST)==report["candidate"] and scripts()==report["scripts"]
                    and ledger and rt.sha256_file(out/"book.json")==ledger,"post binding")
            report["postVerified"]=True
        except Exception as exc:
            report["cleanupErrors"].append(dict(stage="binding",type=type(exc).__name__))
        if report["cleanupErrors"]:
            report.update(quarantined=True,exitCode=1)
        seal_result(out,report)
    return report["exitCode"]


def seal_result(out,report):
    # Exit markers seal the entire directory against further database changes.
    if "i006Exit" in report:
        try:
            with (out/"i006.exit").open("x") as f:
                f.write(str(report["i006Exit"]))
        except OSError as exc:
            report["cleanupErrors"].append(dict(stage="joint-exit",type=type(exc).__name__))
            report["quarantined"]=True
            fail(report,exc)
    save(out/"g3_summary.json",dict(report,end=rt.now_iso()))
    with (out/"g3.exit").open("x") as f:
        f.write(str(report["exitCode"]))


def fail(report,exc):
    report.update(exitCode=1)
    trace=[(Path(t.filename).name,t.name,t.lineno) for t in traceback.extract_tb(exc.__traceback__)]
    report.setdefault("failure",dict(kind=type(exc).__name__,reason=str(exc)[:160] if isinstance(exc,chk.CheckerError)
                                        else "",trace=trace))


if __name__=="__main__":
    raise SystemExit(main())
