"""Offline I/O only. Run the actual G3 command parser and Collector adapter."""
import argparse
import json
import re
import contextlib
from types import SimpleNamespace
from unittest.mock import patch
from pathlib import Path

import test_m14_g3 as old
from test_m14_g3 import src,task,rt,save,PORT,BASE
obs=task.edge.observe
EXTRA=("window","empty-page","source","rule-source","rule-time","rule-count")


class Box(old.Sandbox):
    @contextlib.contextmanager
    def install(self):
        def prom(cmd,**kw):
            assert cmd[0].endswith("prometheus.exe") and cmd[-1].endswith(str(PORT+4))
            proc=SimpleNamespace(pid=73,returncode=None)
            proc.poll=lambda:proc.returncode
            proc.wait=lambda timeout:proc.returncode
            proc.terminate=lambda:setattr(proc,"returncode",1)
            return proc
        with super().install(),patch.object(task.io.live,"sp",SimpleNamespace(Popen=prom)), \
                patch.object(obs,"browser",self.page),patch.object(obs,"http",self.prom_http), \
                patch.object(obs,"time",SimpleNamespace(sleep=lambda _:None)):
            yield

    def page(self,a,path,q):
        self.stamp=obs.d.now()
        n=len(self.facts)
        req=dict(q,metricIds=["RUN-005"],step="5m")
        if self.fault=="window":req["from"]=obs.d.iso(obs.d.when(q["from"])-300000)
        pt=dict(value=1000,count=n,sum=n*1000,systemKey="m1-a",timestamp=q["to"],tags={"model":"demo"})
        hit=dict(status=200,code=0,q=req,meta=dict(applied_systems=["m1-a"],catalog_version="2026-12-12.1"),
                 row=dict(metricId="RUN-005",source="other" if self.fault=="source" else "sql",window="5m",
                          status="FRESH" if n else "NO_DATA",points=[pt] if n else []))
        instant=task.dt.datetime.fromisoformat(q["to"]).astimezone(task.dt.timezone(task.dt.timedelta(hours=8)))
        text=instant.strftime("%Y/%m/%d %H:%M:%S")
        dom="最近已接收5分钟桶均值\n"+("1,000 ms\n桶时间："+text if n else "— ms\n桶时间缺数")
        views=[]
        for i in range(2):
            image=Path(str(path)+(".reload.png" if i else ".png"))
            image.write_bytes(b"offline placeholder")
            views.append(dict(reload=bool(i),start=self.stamp,end=self.stamp,title="RUN-005",network=[hit],
                dom="" if self.fault=="empty-page" else dom,time=text,image=rt.sha256_file(image)))
        root=obs.RELEASE/"frontend"
        served={p.relative_to(root).as_posix():rt.sha256_file(p) for p in (root/"index.html",next(root.rglob("*.js")))}
        result=dict(login=200,views=views,served=served)
        save(path,result)
        return result

    def prom_http(self,port,path):
        assert port==PORT+4
        if path=="rules":
            group=dict(name="m1-committed",lastEvaluation=obs.d.iso(self.stamp),
                       rules=[dict(name=name,health="ok") for name in (obs.RULE,obs.POINTS)])
            return dict(status="success",data=dict(groups=[group]))
        stamp=(self.stamp-(600000 if self.fault=="rule-time" else 0))/1000
        series=[]
        def add(name,v,**tags):
            series.append(dict(metric=dict(tags,__name__=name),values=[[stamp,str(v)]]))
        labels=dict(instance="wrong" if self.fault=="rule-source" else "127.0.0.1:"+str(PORT+7),job="m1-committed")
        add("up",1,**labels)
        n=len(self.facts)
        if n:
            add(obs.POINTS,n,system_key="m1-a")
            for name in (obs.RAW,obs.RULE):
                for k,v in dict(value=1000,sum=n*1000,count=n,p50=500,p95=950,p99=990).items():
                    if self.fault=="rule-count" and name==obs.RULE and k=="count":v+=1
                    add(name,v,**labels,system_key="m1-a",model="demo",metric_id="RUN-005",window="5m",statistic=k)
        return dict(status="success",data=dict(resultType="matrix",result=series))

    def bind(self,plan,out,codec):
        super().bind(plan,out,codec)
        self.decode=self.fault.startswith("decode")
        first,normal,branch=plan["batches"]
        self.batches=iter([first,branch if self.decode else normal])
        self.log=out/"g2-live.log"
        self.log.touch(exist_ok=False)

    def exchange(self,port,path,token,raw=None,proto=False):
        if path=="/metrics":
            if self.fault=="decode-trend":
                return 200,b"unexpected"
            return super().exchange(port,path,token,raw,proto)
        assert path=="/v1/metrics" and port==PORT+5 and token
        if self.decode and not self.sent:
            b=next(self.batches)
            assert src.digest(raw)==b["wireSha"] and proto==(b["encoding"]=="proto")
            self.sent.append(b["id"])
            if self.fault=="decode-leak":
                p=b["points"][0]
                self.lookup[p["producer"],p["event"]].append({"event_id":p["event"]})
            msg=b"unmarshal: invalid character"
            if self.fault=="decode-http":return 400,b'{"code":3,"message":"access denied"}'
            if self.fault=="decode-length":return 400,b"\x08\x03\x12\x01"+msg
            return 400,(b"\x08\x03\x12"+bytes([len(msg)])+msg if proto else
                        src.canonical(dict(code=3,message=msg.decode())))
        code,body=super().exchange(port,path,token,raw,proto)
        if len(self.sent)==1:
            reason=self.rejections[0][1]
            line=f"Dropped governed metric point metric=gen_ai.client.operation.duration, reason={reason}, reasonType=IllegalArgumentException"
            self.log.write_text(line+(" raw=unexpected" if self.fault=="unsafe-log" else ""),encoding="utf8")
            if self.fault=="no-brother":
                self.lookup.pop(("m1a",self.plan["group"]+"-ok"))
        if self.fault=="lost-correction" and len(self.sent)==2:
            self.lookup.clear()
        return code,body


def run(out,codec,case,fault):
    label=case+"-"+fault
    root=out.parent.with_name(out.parent.name+"-"+out.name+"-"+label)
    dest=root/"A"/label
    argv=["--root-dir",str(root),"--out-dir",str(dest),"--group",case,"--port-base",str(PORT),
          "--base-ms",str(obs.d.now()-10000 if obs.d.now()%300000>15000 else obs.d.now()-22000),
          "--release-id",task.lock.RELEASE,"--mode","offline","--first","collector"]
    save(out/(label+".registration.json"),dict(argv=argv,root=root.as_posix(),scripts=task.scripts(),
        test=rt.sha256_file(Path(__file__)),sandbox=rt.sha256_file(Path(old.__file__)),start=rt.now_iso()))
    box=Box(codec,fault)
    with box.install():
        status=task.main(argv,offline=box)
    doc=json.loads((dest/"g3_summary.json").read_bytes())
    result=dict(group=case,fault=fault,path=dest.as_posix(),status=status,sends=box.sent,branch=doc.get("branch"),
                error=doc.get("failure"),result=doc.get("reconciled"),post=doc.get("postVerified"),
                cleanup=doc["cleanupErrors"],sha=rt.sha256_file(dest/"g3_summary.json"))
    save(out/(label+".result.json"),result)
    print(label,status,result["result"],str(result["error"])[:220],flush=True)
    ok=fault in ("good","decode") or fault in EXTRA
    assert int(not ok)==status==doc["exitCode"]==int((dest/"g3.exit").read_text())
    assert result["post"] and not result["cleanup"] and box.revoke and box.opens==box.stopped
    if ok:
        assert doc["i006Exit"]==int((dest/"i006.exit").read_text())==int(fault in EXTRA)
        for r in doc["observations"]:
            assert (r["rule"]=="BLOCKED")==fault.startswith("rule-")
            assert (r["page"]=="BLOCKED")==(fault in ("window","empty-page","source"))
        assert box.sent==[case,case+"-correct"+("-after-decode" if box.decode else "")]
        assert doc["branch"]["brother"]==("absent_after_batch_decode" if box.decode else "committed_once")
        assert result["result"]==dict(facts=1 if box.decode else 2,receipts=1 if box.decode else 3,spans=0,legacy=0)
        assert doc["rejectionLog"]["count"]==int(not box.decode) and len(doc["queries"])==2
    elif fault in ("forbidden","witness"):
        assert not box.sent
    else:
        assert box.sent and len(box.sent)==len(set(box.sent))
    return result


if __name__=="__main__":
    ap=argparse.ArgumentParser()
    ap.add_argument("out",type=Path)
    ap.add_argument("cases",nargs="+",choices=task.edge.CASES)
    ap.add_argument("--faults",nargs="+",choices=[*EXTRA,"good","decode","decode-leak","decode-http","decode-length",
        "decode-trend","lost-correction","unsafe-log","no-brother","wrong-key","lost-refusal","legacy",
        "wrong-sum","forbidden","witness","rule-leak"],default=["good","decode"])
    args=ap.parse_args()
    assert __debug__ and args.out.resolve().parent==Path("D:/m14obs/m14-r3-05-20261224-cg33")
    assert re.fullmatch("a6[a-z0-9]+",args.out.name)
    args.out.mkdir(exist_ok=False)
    with src.Codec(args.out) as codec:
        records=[run(args.out,codec,g,fault) for g in args.cases for fault in args.faults]
    save(args.out/"results.json",records)
