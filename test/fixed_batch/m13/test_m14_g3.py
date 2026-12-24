"""Offline G3 entry tests. Real driver, wire codec, binding, verification and cleanup orchestration."""
import argparse
import collections
import contextlib
import json
from pathlib import Path
import re
from types import SimpleNamespace
from unittest.mock import patch
import urllib.parse
import zipfile

import run_m14_g3 as task
from run_m14_g3 import src,io,rt,d,save,lock,RELEASE,MANIFEST

BASE=1797984000000
PORT=20930
READ=Path.read_bytes
SCAN=Path.rglob
SHA=rt.sha256_file


class Sandbox:
    def __init__(self,codec,fault):
        self.codec=codec
        self.fault=fault
        self.sent=[]
        self.lookup=collections.defaultdict(list)
        self.facts=[]
        self.receipts=[]
        self.spans=[]
        self.state=dict(revision=0,generation=0,through_ms=0)
        self.proc=None
        self.revoke=False
        self.stopped=[]
        self.opens=[]
        self.rejections=[]
        self.fixture={}

    def bind(self,plan,out,codec):
        self.plan,self.out=plan,out
        self.db=out/"db-g2/data/observability.mv.db"
        self.batches=iter(plan["batches"])
        self.fixture["catalog"]=json.loads(MANIFEST.read_bytes())["catalogPublication"]["version"]
        with zipfile.ZipFile(RELEASE/"app.jar") as jar:
            yaml=jar.read("BOOT-INF/classes/observability/metric-catalog-v1.yaml").decode()
        self.header=re.search(r'(?m)^\s*source_sha256:\s*"?([0-9a-f]{64})',yaml)[1]
        self.source=json.loads(lock.FULL.read_bytes())[0]["contentSha256"]
        if self.fault in ("wire","forbidden"):
            path=out/(plan["batches"][0]["id"]+".wire")
            original=path.read_bytes()
            self.replacement=original.replace(b"producer.id",b"private.key") if self.fault=="forbidden" else original+b" "

    @contextlib.contextmanager
    def backend(self,release,out,db,tag,*args,**kwargs):
        kwargs["validate_env"]({"OBS_PROMETHEUS_URL":f"http://127.0.0.1:{args[3]}",**args[-1]})
        if tag=="g2-live":
            env=args[-1]
            online="m1-online" in env["SPRING_PROFILES_ACTIVE"]
            assert len(env["OBS_INGEST_WRITERS"].split(","))==(2 if online else 1)
            assert env["observability.metrics.query-source"]=="sql"
        self.opens.append(tag)
        try:
            if self.fault=="startup" and tag=="g2-live":
                raise RuntimeError("synthetic startup")
            yield
        finally:
            self.stopped.append(tag)
            if self.fault=="exit" and tag=="g2-live":
                raise RuntimeError("synthetic exit")

    def collector(self,cmd,**kwargs):
        assert cmd[0]==str(RELEASE/"tools/collector.exe") and cmd[2].endswith("collector.yaml")
        self.proc=SimpleNamespace(pid=71,returncode=None)
        self.proc.poll=lambda:self.proc.returncode
        self.proc.terminate=lambda:setattr(self.proc,"returncode",1)
        self.proc.wait=lambda timeout:self.proc.returncode
        return self.proc

    def user(self,release,db,scope,role,prefix,register):
        register(prefix)
        return prefix,"offline"

    def login(self,port,user,secret):
        def get(path):
            if path.startswith("admin/m1/state"):
                return dict(self.state)
            raise AssertionError(path)
        def post(path,q):
            if path.endswith("control"):
                return 0
            assert path.endswith("/seal")
            self.state.update(generation=self.state["generation"]+1,through_ms=d.when(q["through"]))
            return self.fault!="seal"
        def raw(path):
            if path.startswith("metrics/catalog"):
                return 200,dict(code=0,data=dict(catalogVersion=self.fixture["catalog"],sourceSha256=self.header,
                                                 contentSha256=self.source))
            assert path.startswith("admin/m1/receipts?")
            q=urllib.parse.parse_qs(path.split("?")[1])
            result=[dict(row) for row in self.lookup[q["producer"][0],q["event"][0]]]
            if self.fault=="missing" and len(self.sent)==1:
                return 200,{}
            if self.fault=="receipt-code":return 200,dict(code=17,data=result)
            if self.fault=="collector-gap" and self.sent[-1].endswith("dual"):
                result=result[:-1]
            if result:
                last=result[-1]
                if self.fault=="wrong-key":last["event_id"]="different"
                if self.fault=="wrong-writer":last["producer"]="other"
                if self.fault=="lost-reason" and last["outcome"]=="REJECTED":last.pop("reason")
                if self.fault=="bogus-replay" and last["outcome"]=="DUPLICATE":last["outcome"]="COMMITTED"
                if self.fault=="wrong-conflict" and last["outcome"]=="CONFLICT":last["reason"]="SEQUENCE_CONFLICT"
                if self.fault=="wrong-ordinal":last["point_no"]=4
                if self.fault=="same-receipt":last["receipt_id"]=1
            return 200,{"data":result}
        def reader(path,q):
            assert path=="metrics/query/batch"
            version="fixed-batch/online-r%d-g%d"%(self.state["revision"],self.state["generation"])
            result={}
            for mid in q["metricIds"]:
                if q["from"]==q["to"]:
                    end=d.when(q["to"])
                    groups=collections.defaultdict(list)
                    for f in self.facts:
                        if f["metric"]==mid and end-300000<f["at"]<=end:
                            groups[f["options"].get("model","demo")].append(f)
                    points=[]
                    for model,rows in groups.items():
                        rows.sort(key=lambda f:f["at"])
                        latest=rows[-1]
                        ts=task.dt.datetime.fromisoformat(q["to"])+task.dt.timedelta(milliseconds=int(self.fault=="offset"))
                        point=dict(timestamp=ts.isoformat(timespec="milliseconds").replace("+00:00","Z"),
                                   systemKey="m1-a",tags={"model":model})
                        if mid=="RUN-005":
                            if latest["options"].get("cumulative"):
                                rows=[latest]
                            count=sum(r["options"].get("count",1) for r in rows)
                            total=sum(r["value"] for r in rows)
                            point.update(count=count,sum=total,value=total/count)
                        else:
                            amount=latest["value"]
                            if latest["options"]["start"]<end-300000 and not (
                                    self.fault=="invent-first" and model=="unknown"):
                                if len(rows)==1:continue
                                amount-=rows[0]["value"]
                            point.update(value=amount)
                        if self.fault=="wrong-sum":point["sum"]+=1
                        points.append(point)
                    result[mid]=dict(metricId=mid,source="sql",status="FRESH" if points else "NO_DATA",points=points)
                    continue
                n=sum(f["value"] for f in self.facts if f["metric"]==mid and d.when(q["from"])<f["at"]<=d.when(q["to"]))
                if self.fault=="stale":n+=1
                point=dict(timestamp=q["to"],value=n)
                m={k:q[k] for k in ("systemKey","from","to")}
                m.update(state="COMPLETE",value=n,source=version,dataStatus="FRESH")
                result[mid]=dict(metricId=mid,status="FRESH",source=version,rangeSummary=m,
                    points=[] if self.fault=="lost-zero" else [point])
            return 200,dict(code=0,meta=dict(catalog_version=self.fixture["catalog"],applied_systems=["m1-a"]),data=result)
        return get,post,raw,reader

    def exchange(self,port,path,token,raw=None,proto=False):
        assert token
        if path=="/metrics":
            return 200,self.metrics().encode()
        if path=="/v1/traces":
            spans=json.loads(raw)["resourceSpans"][0]["scopeSpans"][0]["spans"]
            self.spans.extend(spans)
            return 200,src.canonical(dict(code=0,data=dict(parsed=len(spans),failed=0,quarantined=0,partial=False)))
        b=next(self.batches)
        assert path=="/v1/metrics" and src.digest(raw)==b["wireSha"] and proto==(b["encoding"]=="proto")
        collector=b["route"]=="collector"
        assert port==PORT+(5 if collector else 0)
        self.sent.append(b["id"])
        if b["id"].startswith("auth-"):
            if self.fault=="unauthorized":return 200,b"{}"
            return 401,b""
        denied=0
        for p in b["points"]:
            cause=p["reason"]
            if cause=="EMPTY":continue
            if cause:
                denied+=1
                self.rejections.append((src.payload(p)["scopeMetrics"][0]["metrics"][0]["name"],cause))
            k=p["producer"],p["event"]
            old=self.lookup[k]
            if cause=="POINT_CONFLICT":
                outcome="CONFLICT"
            elif cause:
                outcome="REJECTED"
            elif old:
                outcome="DUPLICATE"
            else:
                outcome="COMMITTED"
                self.state["revision"]+=1
                self.state["generation"]+=1
                self.facts.append(p)
            if not self.plan["group"] in ("duration","cumulative"):
                receipt=dict(receipt_id=len(self.receipts)+1,producer=k[0],event_id=k[1],point_no=0,
                    source_version=1,seq_no=p["seq"],outcome=outcome,reason=cause,
                    revision=old[0]["revision"] if outcome=="DUPLICATE" else self.state["revision"],
                    digest=src.digest(src.canonical(p)))
                old.append(receipt)
                self.receipts.append(receipt)
        if self.fault=="http-only":return 200,b""
        if proto or collector:
            body={}
            if denied and not collector:
                body={"partialSuccess":{"rejectedDataPoints":str(denied+int(self.fault=="proto-count"))}}
            elif not denied and self.plan["group"]=="paths":
                body={"partialSuccess":{"errorMessage":"offline warning"}}
            elif collector:
                body={"partialSuccess":{}}
            return 200,(task.base64.b64decode(self.codec.call("fixture",src.canonical(body))) if proto else src.canonical(body))
        data=dict(parsed=len(b["points"]),accepted=len(b["points"])-denied,quarantined=0)
        if self.fault=="missing-accepted":del data["accepted"]
        if self.fault=="bool-accepted":data["accepted"]=True
        return 200,src.canonical(dict(code=12 if self.fault=="business" else 0,data=data))

    def metrics(self):
        lines=[]
        for mid in {r["metric"] for r in self.facts}:
            rows=[r for r in self.facts if r["metric"]==mid]
            labels='system_key="m1-a",metric_id="'+mid+'"'
            recent=[p for p in rows if p["at"]>max(q["at"] for q in rows)-300000]
            lines.append("workbuddy_committed_points{"+labels+"} "+str(len(recent)))
            for model in {r["options"].get("model","demo") for r in rows}:
                items=[r for r in rows if r["options"].get("model","demo")==model]
                if self.plan["group"]=="cumulative" and model!="gap":
                    continue
                total=sum(p["value"] for p in items)
                if mid=="RUN-005":
                    if model=="cumulative":items=items[-1:];total=items[0]["value"]
                    n=sum(r["options"].get("count",1) for r in items)
                    values=dict(value=total/n,count=n,sum=total)
                else:
                    values=dict(value=items[-1]["value"]-items[-2]["value"] if model=="gap" else total)
                for k,v in values.items():
                    lines.append('workbuddy_committed_window{'+labels+',model="'+model+'",window="5m",statistic="'+k+'"} '+str(v))
        if self.fault=="rule-leak":lines.append('workbuddy_committed_points{system_key="m1-a",metric_id="bad"} 1')
        if self.fault=="gap-spread":lines=[x.replace('"} 3','"} 10') for x in lines]
        return "\n".join(lines)

    def cold(self,db,online):
        assert db==self.db
        auth="3|2|3" if not self.revoke else ("1|0|0" if self.fault=="role" else "0|0|0")
        records=[f"M|{int(self.fault=='legacy')}|{len(self.facts)}|{auth}"]
        for r in self.receipts:
            records.append("P|"+"|".join(str(v) for v in r.values()))
        for p in self.facts:
            opts=p["options"]
            ms=p["kind"]=="ms"
            count=opts.get("count",1)
            bins=opts.get("bins",[1,0] if p["value"]<=1000 else [0,1])
            if self.fault=="exclusive" and p["value"]==1000:bins=[0,1]
            if self.fault=="heartbeat" and p["event"]=="cum3":count+=1
            records.append("|".join(map(str,["F","m1-a",p["metric"],p["at"],p["value"]/count,
                count if ms else "null",p["value"] if ms else "null",json.dumps(bins if ms else []),
                json.dumps(opts.get("bounds",[1000])) if ms else "[]",json.dumps(dict(model=opts.get("model","demo"))),
                src.digest(src.canonical(p)) if self.fault!="wrong-digest" or records[-1].startswith("F|") else "0"*64,
                "CUMULATIVE" if opts.get("cumulative") else "DELTA",p["producer"],
                "other" if self.fault=="cold-key" else p["event"],p["request"],0])))
        for span in self.spans:
            records.append("S|m1-a|%s|%s|%s"%(span["traceId"],span["spanId"],
                "other" if self.fault=="wrong-parent" else span.get("parentSpanId","null")))
        for (metric,reason),n in collections.Counter(self.rejections).items():
            if self.fault not in ("lost-decrease","lost-refusal"):
                records.append(f"R|m1-a|{metric}|{reason}|{n}")
        if self.fault=="bad-fact":records.append(next(r for r in records if r.startswith("F|")))
        return records

    @contextlib.contextmanager
    def install(self):
        def sql(release,db,statements):
            if "checkpoint sync;" in statements:
                self.revoke=True
                return "0|\n0|\n0|"
        def scan(path,pat):
            if pat=="*.mv.db":return iter([self.db])
            return SCAN(path,pat)
        def file_sha(path):
            return src.digest(b"offline DB stub") if path==getattr(self,"db",None) else SHA(path)
        def read(path):
            if path.suffix==".traces" and self.fault in ("span-value","span-field"):
                obj=json.loads(READ(path))
                span=obj["resourceSpans"][0]["scopeSpans"][0]["spans"][0]
                span["name" if self.fault=="span-value" else "unapproved"]="unexpected"
                return src.canonical(obj)
            if path.name.endswith(".witness.json") and self.fault=="witness":return b"{}"
            if path.name.endswith(".wire") and hasattr(self,"replacement"):return self.replacement
            return READ(path)
        with contextlib.ExitStack() as ctx:
            for obj,name,fn in [
                (rt,"port_open",lambda port:self.proc is not None and self.proc.poll() is None and port-PORT in (5,6,8)),
                (rt,"wait_port_closed",lambda port:self.fault!="port"),
                (rt,"run_backend",self.backend),(rt,"run_sql",sql),(rt,"api_login",self.login),
                (rt,"create_user",self.user),
                (rt,"sha256_file",file_sha),(Path,"rglob",scan),(Path,"read_bytes",read),
                (io,"exchange",self.exchange),(io,"cold_lines",self.cold),
                (io,"sp",SimpleNamespace(Popen=self.collector,STDOUT=-2,TimeoutExpired=io.sp.TimeoutExpired)),
                (io.live,"time",SimpleNamespace(time=io.live.time.time,sleep=lambda n:None)),
                (io,"time",SimpleNamespace(sleep=lambda n:None))]:
                ctx.enter_context(patch.object(obj,name,fn))
            yield


FAULTS={"partial":["wire","forbidden","witness","wrong-key","wrong-writer","missing","missing-accepted","bool-accepted",
            "lost-reason","same-receipt","wrong-ordinal","http-only","business","proto-count","stale","bad-fact",
            "cold-key","legacy","role","exit","startup","port","seal","receipt-code","wrong-digest"],
        "app":["wrong-conflict"],"paths":["collector-gap","rule-leak"],"integer":["lost-zero"],"four":["offset"],
        "sampling":["wrong-parent","unauthorized","bogus-replay","span-value","span-field"],"duration":["heartbeat","exclusive"],
        "cumulative":["gap-spread","lost-decrease","invent-first"],"buckets":["lost-refusal","wrong-sum"]}


def run(out,codec,group,fault,first="direct"):
    tag=group+"-"+fault
    root=out.parent.with_name(out.parent.name+"-"+out.name+"-"+tag)
    run=root/"A"/tag
    argv=["--root-dir",str(root),"--out-dir",str(run),"--group",group,"--port-base",str(PORT),
          "--base-ms",str(BASE),"--release-id",lock.RELEASE,"--mode","offline","--first",first]
    box=Sandbox(codec,fault)
    save(out/(tag+".registration.json"),dict(argv=argv,scripts=task.scripts(),test=SHA(Path(__file__)),
                                            start=rt.now_iso(),fault=fault,root=root.as_posix()))
    with box.install():
        status=task.main(argv,offline=box)
    doc=json.loads((run/"g3_summary.json").read_bytes())
    result=dict(group=group,fault=fault,path=run.as_posix(),status=status,at=rt.now_iso(),sends=box.sent,
                failure=doc.get("failure"),cleanup=doc["cleanupErrors"],cold="cold" in doc,post=doc.get("postVerified"),
                result=doc.get("reconciled"),revoked=box.revoke,opened=box.opens,stopped=box.stopped,
                sha=SHA(run/"g3_summary.json"))
    save(out/(tag+".result.json"),result)
    print(tag,status,result["result"],str(result["failure"])[:320],result["cleanup"],flush=True)
    assert status==doc["exitCode"]==int((run/"g3.exit").read_text())==int(fault!="good")
    assert doc["postVerified"] and box.opens==box.stopped
    if fault=="port":
        assert not box.revoke and "cold" not in doc and not any(doc["closed"].values())
        assert [e["stage"] for e in doc["cleanupErrors"]]==["open ports","unsafe database inventory"]
    else:
        assert box.revoke and "cold" in doc
    if fault in ("wire","forbidden","witness"):assert not box.sent
    if fault in ("span-value","span-field"):
        assert doc["failure"]["reason"]=="trace field or value" and not box.spans
        original=box.plan["traces"][0]
        altered=dict(original,spans=[dict(s) for s in original["spans"]])
        obj=json.loads(READ(run/(original["batch"]+".traces")))
        altered["spans"][0]["name" if fault=="span-value" else "unapproved"]="unexpected"
        obj["resourceSpans"][0]["scopeSpans"][0]["spans"]=altered["spans"]
        buf=src.canonical(obj)
        altered["wireSha"]=src.digest(buf)
        try:
            src.trace_guard(box.plan,altered,buf)
        except task.chk.SourceMismatchError as e:
            assert str(e)=="trace field or value"
        else:
            raise AssertionError("self-consistent but unapproved trace")
    if fault in ("role","port","exit"):assert doc["cleanupErrors"] and doc["quarantined"]
    elif fault!="good":assert not doc["cleanupErrors"]
    if fault=="good":
        if group=="partial":
            assert doc["flushWaitStart"] and doc["flushWaitEnd"]
        if group=="four":
            assert all(r["protocol"]=="unkeyed" for r in doc["delivery"] if r["batch"].endswith("-dual"))
            q=doc["queries"][-1]
            assert q["request"]["to"]!=q["body"]["data"]["RUN-005"]["points"][0]["timestamp"]
    if fault=="offset":
        assert doc["failure"]["reason"]=="SQL series"
    if fault=="good":
        assert len(box.sent)==len(box.plan["batches"]) and len(set(box.sent))==len(box.sent)
        if group=="paths":assert sorted(r["protocol"] for r in doc["delivery"])==["unkeyed"]+["warning"]*3
    return result


if __name__=="__main__":
    ap=argparse.ArgumentParser()
    ap.add_argument("out",type=Path)
    ap.add_argument("groups",nargs="+",choices=src.GROUPS)
    ap.add_argument("--faults",action="store_true")
    ap.add_argument("--first",choices=["direct","collector","direct-proto","collector-proto"],default="direct")
    ap.add_argument("--only",nargs="+")
    a=ap.parse_args()
    if a.only:assert a.faults and set(a.only)<={x for g in a.groups for x in FAULTS.get(g,[])}
    assert __debug__ and re.fullmatch("m14-r3-05-[0-9]{8}-[a-z0-9_-]+",a.out.parent.name)
    assert a.out.resolve().parent.parent==Path("D:/m14obs") and a.out.name.startswith("a6")
    a.out.mkdir(exist_ok=False)
    results=[]
    with src.Codec(a.out) as codec:
        for group in a.groups:
            for fault in (FAULTS.get(group,[]) if a.faults else ["good"]):
                if a.only and fault not in a.only:continue
                results.append(run(a.out,codec,group,fault,a.first))
    save(a.out/"results.json",results)
