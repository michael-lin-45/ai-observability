"""INT-TC-006: one encoding per isolated run. No application cursor or warning simulation."""
import argparse
import base64
import contextlib
import json
import re
import sys
import time
import zipfile
from pathlib import Path

import run_m14_g3 as g
from run_m14_g3 import io, src, rt, d, lock, require, save
import i006_observe as view

READY=Path("D:/m14obs/m14-r3-05-20261225-i006-ready")
SOURCE=Path("D:/m14obs/m14-r3-05-20261224-cg31-lc/C/lc/book.json")
SHA="a3b4cecbfab87efc2f4ee07c1edf6eeaee18bf82a472f659c4f026ae0219bcb2"


def scripts():
    return {**g.scripts(),**{p.name:rt.sha256_file(p) for p in (Path(__file__),Path(view.__file__))}}


def book(enc,base):
    require(rt.sha256_file(SOURCE)==SHA,"lc book")
    with zipfile.ZipFile(g.RELEASE/"app.jar") as jar:
        mapping=jar.read("BOOT-INF/classes/semantic-mapping/legacy-default-v1.yaml").decode()
    require(re.search(r"gen_ai\.token\.type:\s+input: RUN-011\s+output: RUN-012\s+value_formats:",mapping),
            "direction contract")
    model="legal0" if enc=="json" else "legal1"
    old=json.loads(SOURCE.read_bytes())
    original,=[b for b in old["batches"] if b["id"]==model+"-dual"]
    require(original["encoding"]==enc and original["route"]=="collector","lc identity")
    triple=original["points"][6:]
    for i,p in enumerate(triple):
        require((p["event"],p["value"],p["options"])==
                (model+"-"+str(i+6),[1250,250,1000][i],{"model":model,"unit":"s" if i==1 else None}),"lc vector")
        p.update(seq=i+1,at=base+(i+1)*1000)
    require(len(triple)==3,"triple")
    def token(name,seq,kind,value,reason="",**options):
        key=enc+"-"+name
        return dict(logical=key,producer="m1a",event=key,request=key,seq=seq,version=1,ordinal=0,
                    metric=src.MID[kind],kind=kind,value=value,reason=reason,at=base+3000,
                    options=dict(model=model,**options))
    groups=[
        ("mixed",[triple[0],triple[1],token("old-in",90001,"in",11,src.UNIT,unit="tok"),
                  token("wrong-direction",90002,"in",13,"UNMAPPED",direction="sideways")]),
        ("boundary",[triple[2],token("old-out",90003,"out",12,src.UNIT,unit="tok"),
                     token("unsafe",90004,"in",9007199254740993,"METRIC_NUMBER_STORAGE_PRECISION_UNSUPPORTED"),
                     token("neg",90005,"in",-1,src.NEG)]),
        ("fixed",[token("input",4,"in",11),token("output",5,"out",12)])]
    return dict(group="i006",model=model,base=base,domain="m1-a",roles=["m1a","m1b"],traces=[],
                source=dict(path=SOURCE.as_posix(),sha=SHA,profile=src.digest(mapping.encode())),
                corrections={enc+"-old-in":enc+"-input",enc+"-old-out":enc+"-output"},
                batches=[dict(id=enc+"-"+name,encoding=enc,route="collector",repeat=False,points=points)
                         for name,points in groups])


def wire(b,codec):
    # Start with the existing identity/field validator, then vary just one enum value.
    points=b["points"]
    obj=dict(resourceMetrics=[src.payload(p) for p in points])
    keys=src.inspect(obj,points)
    for i,(p,rm) in enumerate(zip(points,obj["resourceMetrics"],strict=True)):
        metric=rm["scopeMetrics"][0]["metrics"][0]
        if p["kind"]=="ms":
            h=metric["histogram"]["dataPoints"][0]
            value=p["value"]
            require((metric["unit"],h["sum"],h["count"],h["explicitBounds"],h["bucketCounts"])==
                    ("s" if value==250 else "ms",0.250 if value==250 else value,"1",
                     [1 if value==250 else 1000],["0","1"] if value==1250 else ["1","0"]),"histogram contract")
        else:
            row=metric["sum"]["dataPoints"][0]
            tag,=[x for x in row["attributes"] if x["key"]=="gen_ai.token.type"]
            require(tag["value"]["stringValue"]==("input" if p["kind"]=="in" else "output")
                    and row["asInt"]==str(p["value"]) and metric["unit"]==p["options"].get("unit","{token}"),"token fields")
            if p["reason"]=="UNMAPPED":
                require(p["options"]["direction"]=="sideways","wrong vs absent")
                tag["value"]["stringValue"]="sideways"
                keys[i]["pointSha"]=src.digest(src.canonical(rm))
    raw=src.canonical(obj)
    require(not any(x.encode() in raw for x in src.b2.RESTRICTED_SENTINELS),"forbidden field")
    if b["encoding"]=="proto":
        encoded,decoded=codec.call("write",raw).split(b" ",1)
        require(json.loads(decoded)==obj,"protobuf fields")
        raw=base64.b64decode(encoded,validate=True)
    return raw,keys


def freeze(plan,out,codec):
    for b in plan["batches"]:
        raw,keys=wire(b,codec)
        b.update(wireSha=src.digest(raw),mapping=keys)
        with (out/(b["id"]+".wire")).open("xb") as f:
            f.write(raw)
    save(out/"book.json",plan)
    return rt.sha256_file(out/"book.json")


def guard(raw,b,codec,out):
    check,keys=wire(b,codec)
    disk=json.loads((out/"book.json").read_bytes())
    entry,=[x for x in disk["batches"] if x["id"]==b["id"]]
    same=entry==b and raw==check and src.digest(raw)==b["wireSha"] and keys==b["mapping"]
    require(same and keys,"wire mismatch")
    return dict(mode="receiver_negative_control" if any(p["reason"] for p in b["points"]) else "positive_presend_guard",
                witnessPresent=bool(keys),witnessPassed=same,checkedBeforeSend=True,firstDiskMappingPresent=entry==b,
                claimAppPresendPass=False,points=keys,file=b["id"]+".wire",wireSha=b["wireSha"],at=d.now())


response=g.response


def execute(a,plan,s,codec,out,receipts):
    a._start_prom("i006-prom.log")
    revision=0
    histories={}
    seen=set()
    require(len({b["wireSha"] for b in plan["batches"]})==len(plan["batches"])==3,"payload retry")
    for i,b in enumerate(plan["batches"]):
        require(b["id"] not in seen and b["route"]=="collector" and not b["repeat"],"duplicate send")
        seen.add(b["id"])
        if i:
            if d.now()==s["delivery"][-1]["ack"]:
                time.sleep(.002)
            require(d.now()>s["delivery"][-1]["ack"],"overlapping send intervals")
        r=g.edge.transmit(sys.modules[__name__],a,b,s,codec,out)
        require(r["protocol"]=="unkeyed","unexpected Collector response")
        r.update(summaryOnly=True,sourceCursor="NOT_OBSERVED")
        for p in b["points"]:
            require(p["event"] not in histories,"key reuse")
            rows=a.lookup(p,0,True)
            r["observed"].append(dict(logicalKey=p["logical"],history=rows))
            row=g.check_history(p,[],rows,False)
            revision+=int(not p["reason"])
            require(row["receipt_id"] not in receipts and row["revision"]==revision,"receipt sequence")
            receipts[row["receipt_id"]]=row
            histories[p["event"]]=rows
        r["state"]=a.get_adm("admin/m1/state?system=m1-a")
        require(r["state"]["revision"]==revision,"revision")
        if i==1:
            g.sql_points(a,s,"RUN-005",plan["base"]+3000,{plan["model"]:(2500/3,3,2500)})
            code,raw=io.exchange(a.trend_port,"/metrics",a.scrape)
            s["beforeTrend"]=dict(http=code,raw=raw.decode())
            require(code==200,"before input")
            g.check_trend(dict(plan,batches=plan["batches"][:2]),raw.decode())
            view.capture(a,plan,s,"before")
    for b in plan["batches"]:
        for p in b["points"]:
            require(a.lookup(p,0,False)==histories[p["event"]],"late receipt drift")
    g.readback(a,plan,s)
    view.capture(a,plan,s,"after")


def log_check(out,plan,s):
    path=out/"g2-live.log"
    links=[]
    for n,line in enumerate(path.read_text(encoding="utf8").splitlines(),1):
        if "Dropped governed metric point " not in line:
            continue
        tail=line.split("Dropped governed metric point ",1)[1]
        m=re.fullmatch(r"metric=gen_ai\.client\.token\.usage, reason=([A-Z_]+), reasonType=[A-Za-z]+",tail)
        require(m,"unsafe rejection")
        at=d.when(line.split()[0])
        r,=[r for r in s["delivery"] if r["sent"]<=at<=r["ack"]]
        row,=[o["history"][0] for o in r["observed"] if o["history"][0]["reason"]==m[1]]
        links.append(dict(line=n,at=at,batch=r["batch"],event=row["event_id"],reason=m[1],receipt=row["receipt_id"]))
    want=sorted(p["event"] for b in plan["batches"] for p in b["points"] if p["reason"])
    require(sorted(r["event"] for r in links)==want and len(want)==5,"rejection coverage")
    return dict(sha=rt.sha256_file(path),links=links,method="single candidate by batch interval and reason")


def main(argv,offline=None):
    ap=argparse.ArgumentParser(allow_abbrev=False)
    ap.add_argument("--mode",choices=["offline","live"],required=True)
    ap.add_argument("--encoding",choices=["json","proto"],required=True)
    ap.add_argument("--root-dir",type=Path,required=True)
    ap.add_argument("--tag",required=True)
    ap.add_argument("--port-base",type=int,required=True)
    ap.add_argument("--release-id",choices=[lock.RELEASE],required=True)
    args=ap.parse_args(argv)
    root=args.root_dir
    require(__debug__ and len(argv)==12 and (args.mode=="offline")==(offline is not None) and
            re.fullmatch(args.encoding+r"-[a-z0-9-]+",args.tag) and 20700<=args.port_base<=20981
            and argv.count("--encoding")==1 and argv.count("--root-dir")==1,"exclusive run")
    if offline:
        require(root==READY and root.resolve()==root and (root/"A").resolve()==root/"A","offline root")
        out=root/"A"/args.tag
        rt.assert_mutable_path(out,allowed_root=root)
        out.mkdir(exist_ok=False)
    else:
        out=src.g.validate_g1_run_paths(root,root/"C"/args.tag)
    s=dict(group="i006",mode=args.mode,argv=argv,start=rt.now_iso(),scripts=scripts(),delivery=[],queries=[],
           observations=[],cleanupErrors=[],exitCode=1,sourceCursor="NOT_OBSERVED")
    adapter=None
    receipts={}
    try:
        s["candidate"]=lock.locked_candidate(g.RELEASE,g.MANIFEST)
        save(out/"registration.json",s)
        conduit=contextlib.nullcontext(offline.codec) if offline else src.Codec(out)
        with conduit as codec:
            # Lock the sample clock after startup to keep the triple in one current bucket.
            adapter=io.Adapter(out,dict(group="i006",roles=["m1a","m1b"],batches=[dict(route="collector")]),args.port_base,s)
            if offline:
                offline.prime(adapter.plan,out,codec)
            adapter.start()
            base=d.now()-10000
            if base%300000>=296000:
                base-=5000
            plan=book(args.encoding,base)
            adapter.plan=plan
            s["inputSha"]=freeze(plan,out,codec)
            if offline:
                offline.bind(plan,out,codec)
            require(json.loads((out/"book.json").read_bytes())==plan,"input drift")
            execute(adapter,plan,s,codec,out,receipts)
            s["flushWaitStart"]=rt.now_iso()
            io.time.sleep(35)
            s["flushWaitEnd"]=rt.now_iso()
            s["exitCode"]=0
    except Exception as exc:
        g.fail(s,exc)
    finally:
        if adapter:
            def verify(snapshot):
                state=dict(cold=snapshot)
                try:
                    g.cold_check(plan,state,receipts)
                except Exception as error:
                    g.fail(s,error)
                    raise
                s["beforeReconciled"]=state["reconciled"]
            try:
                adapter.finish(verify if s["exitCode"]==0 else None)
                if s["exitCode"]==0:
                    require(not s["cleanupErrors"],"cleanup")
                    g.cold_check(plan,s,receipts)
                    s["rejectionLog"]=log_check(out,plan,s)
            except Exception as exc:
                g.fail(s,exc)
        try:
            require(lock.locked_candidate(g.RELEASE,g.MANIFEST)==s["candidate"] and scripts()==s["scripts"]
                    and rt.sha256_file(out/"book.json")==s["inputSha"],"binding")
            s["postVerified"]=True
        except Exception as exc:
            s["cleanupErrors"].append(dict(stage="binding",type=type(exc).__name__))
        if s["cleanupErrors"]:
            s.update(quarantined=True,exitCode=1)
        s["i006Exit"]=s["exitCode"]
        g.seal_result(out,s)
    return s["exitCode"]


if __name__=="__main__":
    raise SystemExit(main(sys.argv[1:]))
