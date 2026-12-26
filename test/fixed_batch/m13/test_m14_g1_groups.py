"""G1 offline delta. Only replace external I/O. No service, browser, real socket or DB."""
import contextlib
import copy
import datetime as dt
import io
import json
from pathlib import Path
import socket
import sys
from types import SimpleNamespace
from unittest.mock import patch

import run_m14_g1_fixed_pages as g
import test_m14_g2_adapter as base
from test_m14_g2_adapter import OUT, ROOT

PROOF = Path("D:/m14obs/m14-r3-05-20261224-ag11b/A/java03/witness")
JAVA = json.loads((PROOF/"java.json").read_bytes())
YAML = PROOF/"catalog.yaml"
DB = OUT/"db-g1"
# Independent HTTP fixtures, never read values or verdicts from the driver's input.
VECTORS = {
    "c-tc005": (1400,650,2050,102.5,20,None),
    "b3-nine": (72,18,90,10,9,.1),
    "b3-nine-withdrawn": (None,None,None,None,9,.1),
    "b3-5m-only": (None,None,None,None,9,None),
    "b3-left-bound": (None,None,None,None,9,.1),
    "b3-input-only": (None,None,None,None,5,None),
    "b3-verified-zero": (0,0,0,0,1,None),
    "b3-empty-window": (None,)*6, "b3-left-only": (None,)*6,
    "b3-weighted": (67,33,100,25,4,None), "b3-weighted-reverse": (67,33,100,25,4,None),
}


def response(w, fault=""):
    sk = w["systemKey"]
    data = {}
    for mid in w["metricIds"]:
        value = VECTORS[sk][g.IDS.index(mid)]
        if sk.startswith("b3-weighted") and len(w["metricIds"]) == 1:
            assert mid == "RUN-024"
            value = 10 if w["from"] == g.groups.START else 30
            if fault == "bucket":
                value = 25
        if fault == "leak" and mid == "RUN-014":
            value = 0
        status = "FRESH" if value is not None else "NO_DATA" if not any(VECTORS[sk]) else "WAITING_SOURCE"
        r = data[mid] = dict(metricId=mid, source="fixed-batch/v1", status=status, points=[])
        if mid in g.cache.TARGETS:
            r["canonicalName"] = JAVA["targets"][mid]["query"]["canonicalName"]
        if value is not None:
            r["rangeSummary"] = dict(value=value, state="COMPLETE", source=r["source"], dataStatus=status,
                                     **{k:w[k] for k in ("from","to","systemKey")})
            r["points"] = [dict(timestamp=w["to"], value=value)]
            if mid=="RUN-024":
                if sk.startswith("b3-weighted"):
                    r["points"] = [dict(timestamp=t,value=v,count=n,sum=v*n) for t,v,n in
                                   [(g.groups.MID,10,1),(g.groups.END,30,3)] if w["from"]<t<=w["to"]]
                else:
                    r["points"][0].update(count=VECTORS[sk][4],sum=VECTORS[sk][2])
                r["rangeSummary"].update(count=sum(p["count"] for p in r["points"]),
                                         sum=sum(p["sum"] for p in r["points"]))
    return data


class Redis:
    def __init__(self, fault):
        self.data, self.gets, self.fault = {}, 0, fault

    def connect(self, addr, timeout):
        assert addr == ("127.0.0.1",20812)
        return contextlib.nullcontext(self)

    def sendall(self, packet):
        buf = io.BytesIO(packet)
        args = []
        for _ in range(int(buf.readline()[1:])):
            args.append(buf.read(int(buf.readline()[1:])))
            assert buf.read(2)==b"\r\n"
        assert not buf.read()
        if args == [b"PING"]:
            self.reply = b"+PONG\r\n"
        elif args[0] == b"SET":
            self.data[args[1]] = args[2]
            self.reply = b"+OK\r\n"
        else:
            assert args[0]==b"GET"
            self.gets += 1
            val = self.data[args[1]]
            self.reply = b"$%d\r\n"%len(val) + val + b"\r\n"
            if self.fault=="null"+str(self.gets):
                self.reply = b"$-1\r\n"

    def makefile(self, mode):
        return io.BytesIO(self.reply)


class Box(base.Sandbox):
    def __init__(self, fault):
        super().__init__(fault)
        self.redis = Redis(fault)
        self.facts = []
        self.redis_proc = None

    def launch(self, cmd, **kw):
        env = kw["env"]
        assert "JAVA_TOOL_OPTIONS" not in env and "SPRING_CONFIG_LOCATION" not in env
        assert OUT/"input.json" in self.fs and OUT/"manifest.json" in self.fs
        if cmd[0]==str(g.rt.REDIS_EXE):
            assert cmd[1:5] == ["--bind","127.0.0.1","--port","20812"]
            self.redis_proc = base.Process(3,self.fault)
            return self.redis_proc
        assert cmd[-2:]==["Local","run"] and str(g.cache.JAR) in cmd[-3] and Path(kw["cwd"])==DB
        assert env["SERVER_ADDRESS"]=="127.0.0.1" and env["SERVER_PORT"]=="20810"
        self.starts += 1
        if self.starts==1:
            self.fs[DB/"data/observability.mv.db"]=b"virtual"
        else:
            assert self.starts==2 and env["observability.metrics.fixed-batch.manifest"]==(OUT/"manifest.json").as_posix()
            if self.redis_proc:
                assert env["OBS_REDIS_NAMESPACE"]==g.cache.NS and env["OBS_REDIS_DATABASE"]=="0"
        kw["stdout"].write("Started demo in 1 seconds (process running for 2)")
        kw["stdout"].flush()
        return base.Process(self.starts,self.fault)

    def sql(self, release, db, stmts):
        assert db == DB
        for line in stmts.splitlines():
            if line.startswith("insert into metric_fact("):
                import csv
                parts, = csv.reader([line.split(" values(",1)[1][:-2]], quotechar="'")
                sk, mid, key, _, end, _, _, series = parts[:8]
                at = dt.datetime.fromisoformat(end)-dt.timedelta(hours=8)
                self.facts.append("|".join((sk,mid,key,parts[-1],at.isoformat()+"Z",series)))
        if "insert into auth_user(" in stmts:
            self.owned.append(stmts.split("values('")[1].split("'")[0])
            if self.fault=="partial":
                raise RuntimeError("partial insert")
        if "delete from obs_user_system_scope" in stmts:
            assert all(u in stmts for u in self.owned+["r2bootstrap"])
            self.revoke_seen=True
            return "1|\n0|\n0|" if self.fault=="revoke" else "0|\n0|\n0|"
        return ""

    def java(self, cmd, **kw):
        if cmd[0]=="node":
            self.events.append("ui")
            assert Path(cmd[1])==g.UI_SCRIPT and Path(cmd[3])==g.cache.RELEASE/"frontend"
            self.fs[Path(cmd[2])] = json.dumps(self.ui(json.loads(kw["input"]))).encode()
        elif str(g.COLD) in cmd:
            assert self.revoke_seen and Path(cmd[-1])==DB/"data/observability"
            self.events.append("cold")
            if self.fault=="cold-fact":
                self.facts[0]=self.facts[0].replace("REL-016","RUN-012")
            return SimpleNamespace(stdout="\n".join(["0","0","1" if self.fault=="cold" else "0","0","0"]+self.facts))
        elif "javac.exe" in cmd[0]:
            assert cmd[-1]==str(g.cache.SOURCE)
        else:
            assert str(g.cache.JAR) in cmd and cmd[-1].endswith("PropertiesLauncher")
            assert json.loads(kw["input"])==json.loads((PROOF/"request.json").read_bytes())
            kw["stdout"].write((PROOF/"witness.log").read_bytes())
        return SimpleNamespace(returncode=0, check_returncode=lambda:None)

    def network(self, req, **kw):
        if not req.full_url.endswith("metrics/query/batch"):
            return super().network(req, **kw)
        assert req.full_url=="http://127.0.0.1:20810/api/v1/metrics/query/batch"
        w = json.loads(req.data)
        self.events.append("query")
        body = dict(code=0, data=response(w,self.fault), meta=dict(applied_systems=[w["systemKey"]],
                    catalog_version="2026-12-12.1"))
        stream = io.BytesIO(json.dumps(body).encode())
        stream.status = 200
        return stream

    def ui(self, views):
        results = []
        for sk, view in views.items():
            w = view["window"]
            assert view["checkReload"] and view["user"][0] in self.owned
            data = response(dict(w,metricIds=g.IDS))
            items = [dict(id=k,status=v["status"],source=v["source"],value=v.get("rangeSummary",{}).get("value"))
                     for k,v in data.items()]
            for route,loc in [("/catalog?metricId=RUN-014","zh-CN"),("/insight?tab=token","en-US")]:
                def net(n):
                    ids = g.IDS[:1] if self.fault=="request"+str(n) else g.IDS
                    return dict(code=200, ts=10*n+1,requestTs=10*n,navId=n,requestId=str(n),pageUrl=route,
                                requestedMetricIds=ids,window=w,appliedSystems=[sk],items=items,catalogVersion="2026-12-12.1")
                values = []
                for item in items:
                    no_usage = item["status"]=="WAITING_SOURCE" and item["id"].startswith("RUN")
                    label = ("用量不完整" if no_usage else "暂无数据") if loc=="zh-CN" else (
                             "Incomplete usage" if no_usage else "No data")
                    values.append(str(item["value"]) if item["value"] is not None else label)
                results.append(dict(key=sk,route=route,locale=loc,tz="Asia/Shanghai",network=[net(1)],
                                    networkAfterReload=[net(2)],values=values,valuesAfterReload=values,refreshedMatch=True))
                if sk in ("b3-empty-window","b3-left-only"):
                    for item in items:
                        item.update(pointCount=len(data[item["id"]]["points"]),hasSummary=False,envelopeCode=0)
                    status = "当前范围和窗口没有可核对的同版闭桶。" if loc=="zh-CN" else "No consistent closed batch for this scope and window."
                    assert view["emptyStatus"][loc]==status
                    rec = results[-1]
                    del rec["values"], rec["valuesAfterReload"]
                    rec.update(statusText=status,statusTextAfterReload=status,
                               fixedBatchPanelCount=0,fixedBatchPanelCountAfterReload=0)
        root = g.cache.RELEASE/"frontend"
        assets = {k:g.rt.sha256_file(root/k) for k in ("index.html","assets/index-DZfgdOhi.js")}
        return dict(results=results,errors=0,servedCount=len(assets),served=assets)

    def execute(self, group, plan=False):
        folder = ROOT/"A"/"probe" if plan else OUT
        args = ["g1","--root-dir",str(ROOT),"--out-dir",str(folder),"--group",group]+(["--plan-only"] if plan else [])
        with self.isolate(), patch.object(sys,"argv",args), patch.object(socket,"create_connection",self.redis.connect):
            exitcode = g.main()
        report = json.loads(self.fs[folder/"g1_summary.json"])
        print(json.dumps(dict(group=group,plan=plan,injection=self.fault,exit=exitcode,views=report.get("views"),
                    queries=self.events.count("query"),reads=self.redis.gets,reason=report.get("reason"),
                    error=report.get("failure"),cleanup=report["cleanupErrors"],facts=len(self.facts),
                    cold="cold" in self.events,revoked=self.revoke_seen,scriptHashes=report["scripts"] if not self.fault else {})))
        assert exitcode==report["exitCode"]==int(self.fs[folder/"g1.exit"])==int(bool(self.fault))
        assert report["postVerified"] and report["group"]==group
        if plan:
            assert not self.events and not self.starts and self.redis_proc is None
            return
        assert self.revoke_seen and "cold" in self.events
        if self.fault in ("revoke","cold","cold-fact"):
            assert report["quarantined"] and report["cleanupErrors"]
        if not self.fault:
            assert not report["cleanupErrors"] and self.starts==2
            if group=="cache":
                assert len(self.facts)==47 and self.redis_proc.poll()==1 and self.redis.gets==4
                assert report["views"]==2 and self.events.count("query")==2
            else:
                assert self.redis_proc is None and report["views"]==20 and self.events.count("query")==14


def reject(name, fn, types=(g.chk.CheckerError,)):
    try:
        fn()
    except types as exc:
        print(json.dumps(dict(rejected=name, error=type(exc).__name__, detail=str(exc)[:180])))
        return
    raise AssertionError("unexpected acceptance: "+name)


def empty_delta():
    w = g.groups.window("b3-empty-window",g.groups.START,g.groups.MID)
    box = Box("")
    box.owned.append("viewer")
    doc = box.ui({"b3-empty-window":dict(user=["viewer"],window=w,checkReload=True,emptyStatus=g.NO_SUMMARY)})
    for rec in doc["results"]:
        g.check_empty_view(rec)
        for field,bad in [("statusText",""),("statusTextAfterReload","old"),
                          ("fixedBatchPanelCount",1),("fixedBatchPanelCountAfterReload",1)]:
            reject(rec["locale"]+" "+field,lambda:g.check_empty_view(dict(rec,**{field:bad})))
        for phase in ("network","networkAfterReload"):
            for field,bad in [("value",0),("status","WAITING_SOURCE"),("pointCount",1),
                              ("hasSummary",True),("envelopeCode",1)]:
                alt=copy.deepcopy(rec)
                alt[phase]=copy.deepcopy(alt[phase])
                alt[phase][0]["items"][0][field]=bad
                reject(rec["locale"]+" "+phase+" "+field,lambda:g.check_empty_view(alt))


def source_delta():
    bank = g.prepare("bank")["bank"]
    for side, count in [("A",16),("B",15)]:
        raw = bank[side]["rawTimes"]
        assert len(raw)==count and {item["grid"] for item in raw.values()}=={"2026-12-22T15:05:00Z"}
        assert bank[side]["sameUtcGrid"] is False and bank[side]["grid"][0]["paired"]
        rows = g.g1base.load_hist_rows("bank"+side)
        rows[0]["metric_value"]="999999"
        reject("bank "+side+" raw key",lambda:g.groups.bank_times(side,rows,[]),(ValueError,))
    assert bank["B"]["grid"][1]["cold"] is None and not bank["B"]["grid"][1]["paired"]
    df = g.prepare("df")
    assert len(df["historicalFacts"]["pairs"])==16 and len(df["historicalFacts"]["requests"])==14
    _, parsed, _ = g.groups.df_inputs()
    parsed["turns"][0]["mainInput"]+=1
    reject("DF wrong main",lambda:g.groups.df_facts(parsed,[]))
    assert [s["expectedFormal"] for s in df["expectedChain"]]==[3846,9493,9493,9493,None]
    print(json.dumps(dict(bankPairs=[16,15],missingCold=bank["B"]["grid"][1],dfPairs=16)))


def mutations():
    assert g.rt.sha256_file(PROOF/"witness.log")=="ccb9f18ec41f4fcef6be01644141620869215776355b89c28f810b6f4300a116"
    assert json.loads((PROOF/"witness.log").read_text().split("G1_WITNESS=")[1])==JAVA
    targets = g.cache.validate_java(JAVA,YAML)
    for mid, other in (("REL-016","RUN-014"), ("RUN-014","REL-016")):
        for label in ("absent","swap","grants","tags","window","version","no-points","boolean","miss","old-key"):
            proof = copy.deepcopy(JAVA)
            row = proof["targets"][mid]
            if label=="absent":
                del proof["targets"][mid]
            elif label=="swap":
                row["observedGetKey"] = targets[other]["observedGetKey"]
            elif label=="grants":
                row["query"]["grantedSystemKeys"].append("other")
            elif label=="tags":
                row["query"]["tags"]["other"]="tag"
            elif label=="window":
                row["query"]["from"]="2026-12-23T02:00:00.001Z"
            elif label=="version":
                proof["catalogVersion"]="previous"
            elif label=="no-points":
                row["encoded"]=json.dumps(dict(json.loads(row["encoded"]),points=[]))
            elif label=="boolean":
                obj = json.loads(row["encoded"])
                obj["points"][0]["value"]=False
                row["encoded"]=json.dumps(obj)
            elif label=="miss":
                row["hit"]["source"]="sql"
            else:
                row["fingerprint"]="308614c8175d7bdcc0ec19c3a3c86e1c80a93309d0651bc0e337690c06172025"
            reject(mid+"-"+label,lambda:g.cache.validate_java(proof,YAML))
        row = targets[mid]
        value, expected = g.cache.TARGETS[mid]
        args = [YAML,JAVA["catalogVersion"],mid,row["query"]["canonicalName"],row["observedGetKey"],
                1797991200000,1797991500000,"5m","c-tc005",["c-tc005"],g.cache.NS,row["encoded"],
                row["encoded"],value,expected,expected]
        reject(mid+"-no-independent-key", lambda:g.chk.check_redis_pollution_plan(*args))
        g.chk.check_redis_pollution_plan(*args,row["observedGetKey"])
    for fault in ("null1","null2","null3","null4","leak"):
        redis = Redis(fault)
        with patch.object(socket,"create_connection",redis.connect):
            reject(fault, lambda:g.cache.exercise(JAVA,YAML,20812,lambda path,w:response(w,fault),{}))
        if fault=="leak":
            assert redis.gets==4

    refs, src, mixed = g.groups.df_inputs()
    chain = g.groups.df_chain(src,mixed)
    reject("chat slice",lambda:g.groups.df_chain(src,src["turns"][:6]))
    reject("cross 14",lambda:g.groups.df_chain(src,mixed,combine=True))
    reject("mixed swapped",lambda:g.groups.df_chain(src,[dict(mixed[0],ids="another")]+mixed[1:]))
    reject("200 hides failure",lambda:g.groups.df_chain(src,mixed[:4]+[dict(mixed[4],success=1)]+mixed[5:]))
    changed = copy.deepcopy(src)
    changed["turns"][0].update(inputTokens=795,outputTokens=497)
    reject("old aggregate-equivalent chat", lambda:g.groups.df_chain(changed,mixed))
    keys=chain["expectedReverseReplayKeys"]
    for n, seq in enumerate(([keys], [keys,keys[::-1]], [keys,keys[:-1]])):
        reject("DF reverse "+str(n),lambda:g.groups.project(chain["calls"],keys,seq,keys[-1]))
    turns=g.groups.formula()["datasets"][0]["turns"]
    for i, change in [(3,dict(at=turns[0]["at"])),(7,dict(modelCalled=False)),(8,dict(terminalState="BUSINESS_FAILED")),
                      (8,dict(receiptIn="MISSING"))]:
        alt=copy.deepcopy(turns)
        alt[i].update(change)
        reject("cohort "+str(change),lambda:g.groups.nine(alt))
    for path in (PROOF.parents[2], g.cache.RELEASE, g.groups.D, base.HIST, ROOT/"../escape"):
        reject(path.name,lambda:g.validate_g1_run_paths(path,path/"B"/"probe",dry_run=True),
               (PermissionError, FileExistsError))
    for flags in ([],["--group","df"],["--group","bank"],["--group","formula","--group","cache"]):
        with Box("").isolate(),patch.object(sys,"argv",["g1","--root-dir",str(ROOT),"--out-dir",str(OUT)]+flags), \
                contextlib.redirect_stderr(io.StringIO()):
            reject("CLI "+str(flags),g.main,(SystemExit,))


if __name__=="__main__":
    if not __debug__:
        raise RuntimeError("assertions required")
    mutations()
    empty_delta()
    source_delta()
    for name in ("bank","df"):
        Box("").execute(name,True)
    for name, faults in (("cache", ("","leak","request1","request2","revoke","cold","partial","cold-fact")),
                         ("formula", ("","bucket"))):
        for fault in faults:
            Box(fault).execute(name)
    print(json.dumps(dict(mode="OFFLINE_IO_ONLY",complete=True)))
