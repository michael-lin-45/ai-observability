"""Offline-only exercise of run_i006.main, replacing external I/O at G3's existing seams."""
import datetime as dt
import json
import sys
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch

import run_i006 as run
import test_m14_g3 as old
from test_m14_g3_edge import Box, PORT, obs
from run_i006 import READY, d, rt, save, src

FAULTS=("good","direction","wrong-key","lost-reason","wrong-sum","rule-leak","rule-count","missing","witness",
        "rule-time","rule-source","rule-model","rule-direction","window","mean","count","sum","scope",
        "range","reload","unsafe-log","lost-log","exclusive","cold-key","lost-refusal","pre-drift","role")


class Fixture(Box):
    def prime(self,plan,out,codec):
        old.Sandbox.bind(self,plan,out,codec)
        self.log=out/"g2-live.log"
        self.log.touch(exist_ok=False)

    def bind(self,plan,out,codec):
        old.Sandbox.bind(self,plan,out,codec)
        if self.fault=="direction":
            path=out/(plan["batches"][0]["id"]+".wire")
            original=path.read_bytes()
            self.replacement=original.replace(b"sideways",b"outbound")
            assert self.replacement!=original

    def exchange(self,port,path,token,raw=None,proto=False):
        n=len(self.rejections)
        result=old.Sandbox.exchange(self,port,path,token,raw,proto)
        if path=="/metrics":
            return result
        assert port==PORT+5
        now=dt.datetime.now().astimezone().isoformat(timespec="milliseconds")
        with self.log.open("a",encoding="utf8") as f:
            for metric,reason in self.rejections[n:]:
                if self.fault=="lost-log":
                    continue
                suffix=", value=1" if self.fault=="unsafe-log" else ""
                f.write(f"{now} WARN Dropped governed metric point metric={metric}, reason={reason}, reasonType=Invalid{suffix}\n")
        return result

    def cold(self,db,online):
        rows=super().cold(db,online)
        if self.fault=="pre-drift" and not self.revoke:
            return [r for r in rows if not r.startswith("P|")]
        return rows

    def page(self,a,path,q):
        self.stamp=d.now()
        rows=[p for p in self.facts if p["kind"]=="ms"]
        n=len(rows)
        total=sum(p["value"] for p in rows)
        text=dt.datetime.fromisoformat(q["to"]).astimezone(dt.timezone(dt.timedelta(hours=8))).strftime("%Y/%m/%d %H:%M:%S")
        req=dict(q,metricIds=["RUN-005"],step="5m")
        if self.fault=="window":
            req["from"]=d.iso(d.when(q["from"])-300000)
        pt=dict(count=n+int(self.fault=="count"),sum=total+int(self.fault=="sum"),value=total/n,
                tags=dict(model=rows[0]["options"]["model"]),systemKey="m1-a",timestamp=q["to"])
        hit=dict(q=req,status=200,code=0,meta=dict(applied_systems=["other" if self.fault=="scope" else "m1-a"],
                 catalog_version="2026-12-12.1"),row=dict(metricId="RUN-005",source="sql",status="FRESH",
                 window="5m",points=[pt],rangeSummary=dict(state="NOT_ENABLED",count=n if self.fault=="range" else None,
                 sum=None,value=None)))
        root=obs.RELEASE/"frontend"
        served={p.relative_to(root).as_posix():rt.sha256_file(p) for p in (root/"index.html",next(root.rglob("*.js")))}
        report=dict(login=200,served=served,views=[])
        for i in range(2):
            img=Path(str(path)+(".reload.png" if i else ".png"))
            img.write_bytes(b"offline fixture")
            mean=total/n+int(self.fault=="mean")
            dom=f"范围汇总未启用\n最近已接收5分钟桶均值\n{mean:.1f} ms\n桶时间：{text}"
            report["views"].append(dict(start=self.stamp,end=self.stamp,network=[hit],time=text,title="RUN-005",
                dom="" if i and self.fault=="reload" else dom,reload=bool(i),image=rt.sha256_file(img)))
        save(path,report)
        return report

    def prom_http(self,port,path):
        if path=="rules":
            return super().prom_http(port,path)
        assert port==PORT+4
        labels=dict(job="m1-committed",instance="wrong" if self.fault=="rule-source" else f"127.0.0.1:{PORT+7}")
        ts=(self.stamp-(600000 if self.fault=="rule-time" else 0))/1000
        result=[]
        def add(name,v,**tags):
            result.append(dict(metric=dict(tags,__name__=name),values=[[ts,str(v)]]))
        add("up",1,**labels)
        add(obs.POINTS,len(self.facts),system_key="m1-a")
        for mid in {p["metric"] for p in self.facts}:
            rows=[p for p in self.facts if p["metric"]==mid]
            total=sum(p["value"] for p in rows)
            tags=dict(model="other" if self.fault=="rule-model" else rows[0]["options"]["model"],
                      system_key="m1-a",window="5m",metric_id=mid,**labels)
            if mid=="RUN-005":
                values=dict(count=len(rows),sum=total,value=total/len(rows),p50=750,p95=1000,p99=1000)
            else:
                tags["gen_ai_token_type"]="wrong" if self.fault=="rule-direction" else ("input" if mid=="RUN-011" else "output")
                values=dict(value=total)
            for name in (obs.RAW,obs.RULE):
                for stat,val in values.items():
                    add(name,val+int(self.fault=="rule-count" and stat=="count" and name==obs.RULE),statistic=stat,**tags)
        return dict(status="success",data=dict(resultType="matrix",result=result))


def test(folder,codec,enc,fault):
    tag=enc+"-"+folder.name+"-"+fault
    argv=["--mode","offline","--root-dir",str(READY),"--encoding",enc,"--tag",tag,
          "--port-base",str(PORT),"--release-id",run.lock.RELEASE]
    save(folder/(tag+".registration.json"),dict(argv=argv,scripts=run.scripts(),start=rt.now_iso(),
         test=rt.sha256_file(Path(__file__)),sandbox=rt.sha256_file(Path(old.__file__)),edge=rt.sha256_file(Path(sys.modules[Box.__module__].__file__))))
    box=Fixture(codec,fault)
    with box.install(),patch.object(run.view,"time",SimpleNamespace(sleep=lambda _:None)):
        status=run.main(argv,box)
    out=READY/"A"/tag
    s=json.loads((out/"g3_summary.json").read_bytes())
    result=dict(tag=tag,exit=status,observed=s.get("reconciled"),error=s.get("failure"),cleanup=s["cleanupErrors"],
                sent=box.sent,sha=rt.sha256_file(out/"g3_summary.json"))
    save(folder/(tag+".result.json"),result)
    print(tag,status,str(result["error"])[:135],flush=True)
    assert status==int(fault!="good")==s["exitCode"]==int((out/"g3.exit").read_text())==int((out/"i006.exit").read_text())
    assert s["postVerified"] and box.revoke and box.stopped==box.opens and all(s["closed"].values())
    assert len(box.sent)==len(set(box.sent)) and len(s["validatedProfiles"])==2
    if fault=="good":
        assert s["beforeReconciled"]==s["reconciled"]==dict(facts=5,receipts=10,legacy=0,spans=0)
        assert len(box.sent)==3 and s["businessStable"] and len(s["rejectionLog"]["links"])==5
        assert len(s["observations"])==2 and not s["cleanupErrors"]
    if fault=="direction":
        assert not box.sent and s["failure"]["reason"]=="wire mismatch"
    if fault=="witness":
        assert not box.sent and s["failure"]["reason"]=="edge presend"
    if fault=="missing":
        assert len(box.sent)==1 and s["failure"]["reason"]=="receipt envelope"
    if fault=="pre-drift":
        assert not s["businessStable"] and any(x["stage"]=="pre-reconcile" for x in s["cleanupErrors"])
    if fault!="good":
        assert s["failure"]["kind"]!="AssertionError" and s["failure"]["trace"][-1][0]!="test_i006.py"
    return result


if __name__=="__main__":
    assert __debug__ and sys.argv[1].isalnum() and READY.resolve()==READY
    folder=READY/"checks"/sys.argv[1]
    folder.mkdir(exist_ok=False)
    with src.Codec(folder) as codec:
        results=[]
        for job in sys.argv[2:]:
            enc,fault=job.split("/")
            assert enc in ("json","proto") and fault in FAULTS
            results.append(test(folder,codec,enc,fault))
        assert results
    save(folder/"results.json",results)
