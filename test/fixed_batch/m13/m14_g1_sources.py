"""Local trend evidence, kept separate from exact facts. No writes outside a new private TSDB."""
import copy
import datetime as dt
import hashlib
import json
from pathlib import Path
import struct
import subprocess
import time
import urllib.parse
import urllib.request

import run_m14_g1_fixed_pages as g
from m14_g2_contract import require

START,MID,END=("2026-12-22T15:"+m+":00Z" for m in ("00","05","10"))
RAW="workbuddy_gen_ai_client_token_usage_total"
RULE="workbuddy:metric:window_value"


def epoch(value):
    return int(dt.datetime.fromisoformat(value).timestamp())


def trend():
    sk="g1-trend-only"
    d=g.b3mod.derive_batch_from_turns(sk,"v1",START,MID,[],minute_res=True,bucket_ends=[MID])
    d["manifest"]["coverage"][0]["accepted"]=None
    d.update(window=g.groups.window(sk,START,MID),expected=[None]*6,statuses=dict.fromkeys(g.IDS,"NO_DATA"))
    labels=dict(__name__=RAW,system_key=sk,metric_id="RUN-011",gen_ai_token_type="input",instrument="counter")
    samples=[[epoch(START)+sec,17] for sec in range(15,301,15)]
    return dict(group="trend",case="PLT-TC-005",datasets=[d],series=[dict(metric=labels,values=samples)],
                origin="isolated counter fixture, no formal points")


def varint(n):
    require(n>=0,"negative encoding")
    return bytes([n]) if n<128 else bytes([128+(n&127)])+varint(n>>7)


def message(tag,payload):
    return varint(8*tag+2)+varint(len(payload))+payload


def encode(series):
    # WriteRequest, repeated TimeSeries. Use a single Snappy literal, no dictionary.
    data=b""
    for line in series:
        labels=b"".join(message(1,message(1,k.encode())+message(2,v.encode()))
                        for k,v in sorted(line["metric"].items()))
        points=b"".join(message(2,b"\x09"+struct.pack("<d",float(v))+b"\x10"+varint(int(ts*1000)))
                        for ts,v in line["values"])
        data+=message(1,labels+points)
    n=len(data)-1
    size=(n.bit_length()+7)//8
    require(60<=n<2**32,"literal size")
    return varint(n+1)+bytes([(59+size)<<2])+n.to_bytes(size,"little")+data


def result(response,kind):
    body=response["body"]
    require(response["http"]==200 and body["status"]=="success" and not body.get("warnings")
            and body["data"]["resultType"]==kind,"Prometheus response")
    return body["data"]["result"]


def compare(plan,record):
    raw=result(record["raw"],"matrix")
    expected={tuple(sorted(s["metric"].items())):[(t,float(v)) for t,v in s["values"]] for s in plan["series"]}
    require(len(raw)==len(expected) and all(
        [(t,float(v)) for t,v in s["values"]]==expected.get(tuple(sorted(s["metric"].items()))) for s in raw),
        "trend raw sample mismatch")
    points=result(record["estimate"],"vector")
    require(len(points)==1,"missing or ambiguous trend")
    p=points[0]
    d,=plan["datasets"]
    require(p["metric"]["system_key"]==d["sk"] and p["value"][0]==epoch(d["window"]["to"])
            and record["window"]==d["window"],"trend domain/grid")
    if plan["group"]=="trend":
        require(p["metric"]["metric_id"]=="RUN-011" and float(p["value"][1])==0 and not d["rows"]
                and len(raw[0]["values"])==20 and all(float(v)>0 for _,v in raw[0]["values"]),"trend only zero")
    else:
        require(p["metric"]["metric_id"]=="RUN-014" and float(p["value"][1])==plan["grid"][0]["hot"],
                "historical estimate")


class Trend:
    def __init__(self,out,port,plan,s):
        self.out,self.port,self.plan=out,port,plan
        self.log=s["trend"]=dict(origin=plan["origin"],reads=[])
        self.proc=self.file=None
        self.client=urllib.request.build_opener(urllib.request.ProxyHandler({}))
        self.url="http://127.0.0.1:"+str(port)

    def start(self):
        config=self.out/"local.yml"
        with config.open("x") as f:
            f.write("scrape_configs: []\n")
        cmd=[str(g.cache.RELEASE/"tools/prometheus.exe"),"--config.file="+str(config),
             "--storage.tsdb.path="+str(self.out/"tsdb"),"--web.enable-remote-write-receiver",
             "--web.listen-address=127.0.0.1:"+str(self.port)]
        require(not g.rt.port_open(self.port),"occupied TSDB")
        self.file=(self.out/"prom.log").open("xb")
        self.proc=subprocess.Popen(cmd,cwd=self.out,env=g.rt.isolated_env(),stdout=self.file,stderr=self.file)
        self.log.update(pid=self.proc.pid,cmd=cmd,start=g.rt.now_iso())
        for _ in range(100):
            require(self.proc.poll() is None,"premature TSDB exit")
            try:
                with self.client.open(self.url+"/-/ready",timeout=1) as r:
                    if r.status==200:
                        break
            except OSError:
                time.sleep(.2)
        else:
            raise TimeoutError("TSDB")
        body=encode(self.plan["series"])
        with (self.out/"write.snappy").open("xb") as f:
            f.write(body)
        req=urllib.request.Request(self.url+"/api/v1/write",body,{"Content-Encoding":"snappy",
                "Content-Type":"application/x-protobuf","X-Prometheus-Remote-Write-Version":"0.1.0"})
        with self.client.open(req,timeout=10) as r:
            self.log.update(write=r.status,at=g.rt.now_iso())
            require(r.status==204,"TSDB write")

    def observe(self):
        d,=self.plan["datasets"]
        w=d["window"]
        row=dict(at=g.rt.now_iso(),window=w)
        self.log["reads"].append(row)
        selector='{system_key="'+d["sk"]+'"}'
        expr='sum by(system_key,metric_id)(increase('+RAW+selector+'[5m]))' if self.plan["group"]=="trend" else (
            RULE+'{system_key="'+d["sk"]+'",metric_id="RUN-014",window="5m"}')
        for key,query in [("raw",selector+"[5m]"),("estimate",expr)]:
            url=self.url+"/api/v1/query?"+urllib.parse.urlencode(dict(query=query,time=w["to"]))
            with self.client.open(url,timeout=10) as r:
                row[key]=dict(url=url,http=r.status,body=json.load(r))
        compare(self.plan,row)

    def stop(self):
        try:
            if self.proc and "exit" not in self.log:
                early=self.proc.poll() is not None
                if not early:
                    self.proc.terminate()
                try:
                    self.proc.wait(timeout=10)
                except subprocess.TimeoutExpired:
                    self.proc.kill()
                    self.proc.wait(timeout=10)
                    raise
                self.log.update(exit=self.proc.returncode,end=g.rt.now_iso(),closed=g.rt.wait_port_closed(self.port))
                require(not early and self.log["exit"] in (0,1,-15) and self.log["closed"],"TSDB shutdown")
        finally:
            if self.file:
                self.file.close()


BANK_LEDGER=Path("D:/m14obs/m14-r3-05-20261224-ag11b/A/inputs02/bank.json")
PAIR=Path("D:/CodexScratch/agent-insight-poc/df/docs/tests/observability/agent-insight-poc-1222/bank/同场基准对照.md")


def instant(value):
    stamp=dt.datetime.fromisoformat(value)-dt.timedelta(hours=8)
    precision="seconds" if not stamp.microsecond else ("microseconds" if stamp.microsecond%1000 else "milliseconds")
    return stamp.isoformat(timespec=precision)+"Z"


def digest(row):
    parts=[row["system_key"],row["metric_id"],row["fingerprint"],instant(row["window_start"]),
           instant(row["window_end"]),row["temporality"],str(float(row["metric_value"])),
           row["tags_json"],row["source_series_key"],row["source"]]
    return hashlib.sha256("\n".join(parts).encode()).hexdigest()


def bank(side):
    lock=g.groups.locked
    snap=g.groups.BANK/"prom-snapshot.json"
    refs=[lock(BANK_LEDGER,"3f529ae69708eadb5dd611941073e90d899abb09d704d3ed3ebfe7d9819043fe"),
          lock(snap,"7bfd7f49e747bfe58b1d0fdb32c5b4afeccf434a9a88708027e73325867744e4"),
          lock(PAIR,"10b5ca67e4dd4b33539cf02804e33d3e901948b432ebe2ed6f3b59a1514e409e")]
    source=json.loads(BANK_LEDGER.read_bytes())
    require(source==g.groups.bank(),"input relock")
    old=source["bank"][side]
    w=old["frozenWindow"]
    sk=w["systemKey"]
    group="bank"+side
    rows=g.g1base.load_hist_rows(group)
    manifest,=[m for m in json.loads(g.lock.FULL.read_bytes()) if m["system"]==sk and m["from"]==w["from"]]
    proofs={v["fingerprint"]:v for v in manifest["proofs"]}
    changes=[]
    for r in rows:
        k=r["fingerprint"]
        proof=proofs[k]
        require(digest(r)==proof["digest"] and sk==r["system_key"],"pre-conversion identity")
        raw=old["rawTimes"][k]
        for field in ("window_start","window_end","observed_at","ingested_at"):
            before=dt.datetime.fromisoformat(r[field])
            r[field]=(before-dt.timedelta(hours=1)).isoformat(sep=" ")
            require(dt.datetime.fromisoformat(instant(r[field])).replace(tzinfo=None)==before-dt.timedelta(hours=9),
                    "UTC mismatch")
        stamp=instant(r["window_end"])
        ns=raw["endNs"]
        expected=dt.datetime.fromtimestamp(ns//10**9,dt.timezone.utc)+dt.timedelta(microseconds=(ns%10**9+500)//1000)
        require(dt.datetime.fromisoformat(stamp)==expected and START<stamp<=MID,"raw OTLP time")
        changes.append(dict(key=k,before=proof["digest"],after=digest(r),raw=raw,utc=stamp))
        proof["digest"]=digest(r)
    require(manifest["revision"]==group and len(manifest["coverage"])==1,"historical batch")
    manifest.update({"from":START,"to":END,"completeThrough":MID,"asOf":"2026-12-22T15:07:00Z"})
    manifest["coverage"][0]["end"]=MID
    values=[8777,1283,10060,2515,4,None] if side=="A" else [8990,957,9947,2486.75,4,None]
    d=dict(sk=sk,rows=rows,manifest=manifest,window=g.groups.window(sk,START,MID),expected=values)
    grid=old["grid"]
    require(grid[0]["cold"]==values[2] and grid[0]["paired"] and grid[0]["end"]==MID,"closed pair")
    series=json.loads(snap.read_bytes())
    selected=[v for v in series[1]+series[2] if v["metric"]["system_key"]==sk]
    hot,=[v for v in selected if v["metric"].get("metric_id")=="RUN-014"]
    points=dict(hot["values"])
    require(float(points[epoch(MID)])==grid[0]["hot"],"snapshot corroboration")
    plan=dict(group=group,case="PLT-TC-003" if side=="A" else "PLT-TC-004",datasets=[d],
              sources=refs+source["sources"],conversion=changes,grid=grid,history=old["historical"],
              snapshot014={s:float(points[epoch(s)]) for s in (MID,END)})
    if side=="A":
        plan["series"]=[dict(metric=v["metric"],values=[[t,x] for t,x in v["values"] if epoch(START)<t<=epoch(MID)])
                        for v in selected]
        plan["origin"]="historical raw and recording-rule snapshot replay, no live bank"
    else:
        require(len(grid)==2 and grid[1]["end"]==END and not grid[1]["paired"] and grid[1]["cold"] is None
                and END not in old["historical"]["cold"]["RUN-014"],"unpaired historic point")
    return plan


def bank_probe(plan,report,post,observer,out,views,exps,http,ui):
    d,=plan["datasets"]
    sk=d["sk"]
    window=d["window"]
    original,=report["responses"]
    closed=original["body"]["data"]
    version="fixed-batch/"+plan["group"]
    open_only=post("metrics/query/batch",dict(g.groups.window(sk,MID,END),metricIds=g.IDS))
    partial=post("metrics/query/batch",dict(g.groups.window(sk,START,END),metricIds=g.IDS))
    for mid,value in zip(g.IDS,d["expected"],strict=True):
        o,p,c=open_only[mid],partial[mid],closed[mid]
        require(o["status"]=="WAITING_EVALUATION" and not o["points"] and not o.get("rangeSummary")
                and o["source"]==p["source"]==c["source"]==version and p["points"]==c["points"]
                and p["status"]==c["status"] and p["metricId"]==o["metricId"]==mid,"open bucket "+mid)
        if value is None:
            require(mid=="REL-001" and not p.get("rangeSummary"),"no minute evidence")
        else:
            require(p["rangeSummary"]==dict(c["rangeSummary"],state="PARTIAL",reason="OPEN_BUCKET")
                    and [(i["timestamp"],i["value"],i["systemKey"]) for i in p["points"]]==[(MID,value,sk)],
                    "partial inclusion "+mid)
    report["paired"]=[]
    for point in plan["grid"]:
        hits=[p for p in partial["RUN-014"]["points"] if p["timestamp"]==point["end"]]
        require([p["value"] for p in hits]==([point["cold"]] if point["paired"] else []),"historic pairing")
        report["paired"].append(dict(historical=point,formal=hits))
    if observer:
        observer.stop()
        report["isolation"]=dict(at=g.rt.now_iso(),port=observer.port)
        require(not g.rt.port_open(observer.port),"trend still active")
        again=post("metrics/query/batch",dict(window,metricIds=g.IDS))
        require(again==closed,"isolated six results drift")
        dest=out/"isolated"
        dest.mkdir()
        dom=g.run_ui(g.cache.RELEASE,dest/"g1.dom.json",views,http,ui)
        g.chk.check_ui_dom(dom,exps)
        require(not g.rt.port_open(observer.port),"trend reconnected")
        report["isolation"].update(views=len(exps),end=g.rt.now_iso())
