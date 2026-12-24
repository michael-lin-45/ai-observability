"""G3-2 Collector-only delta. Reuse the live G3 lifecycle, SQL, cold and protocol gates."""
import copy
import json
import re
from pathlib import Path

import m14_g3_inputs as src
import m14_g3_io as io
import m13_runtime as rt
import m13_checkers as chk
import m14_g3_observe as observe
from m14_g2_contract import require
from m14_g1_cache import save

CASES=("json-negative","json-nan","proto-nan")
ARCHIVE=Path("D:/m14obs/m14-r3-05-20261224-cg31/C-index.json")
LOCK="38dba564b7f7ce8f993c522a77a90b98ab2c5c59869d793a3fb31f8b3a407a78"


def book(case,base):
    require(case in CASES and rt.sha256_file(ARCHIVE)==LOCK,"archive identity")
    archive=json.loads(ARCHIVE.read_bytes())
    b1=archive["runs"]["b1"]
    root=Path(b1["out"])
    require(rt.sha256_file(root/"book.json")==b1["book"] and
            rt.sha256_file(root/"g3_summary.json")==b1["summary"],"b1 identity")
    old=json.loads((root/"book.json").read_bytes())
    evidence=json.loads((root/"g3_summary.json").read_bytes())
    original={b["id"]:b for b in old["batches"]}
    source=original[case]
    expected="INVALID_BUCKET_COUNT" if case=="json-negative" else "INVALID_HISTOGRAM_VALUE"
    good,bad=source["points"]
    require(source["route"]=="direct" and not good["reason"] and bad["reason"]==expected and
            (bad["options"]=={"bins":[-1,2]} if case=="json-negative" else bad["options"]=={"nonfinite":True}),
            "historical negative")
    prev=[]
    for key in (case,case+"-correct"):
        b=original[key]
        obs,=[r for r in evidence["delivery"] if r["batch"]==key]
        require(b["wireSha"]==obs["wire"]==rt.sha256_file(root/(key+".wire")),"historical wire")
        for p,o in zip(b["points"],obs["observed"],strict=True):
            r=o["history"][-1]
            require(r["event_id"]==p["event"] and r["producer"]==p["producer"] and r["reason"]==p["reason"]
                    and r["outcome"]==("REJECTED" if p["reason"] else "COMMITTED"),"historical receipt")
        prev.append(dict(batch=key,sha=b["wireSha"],observed=obs["observed"]))
    batches=[]
    for name,seq in ((case,1),(case+"-correct",2),(case+"-correct",1)):
        points=copy.deepcopy(original[name]["points"])
        for p in points:
            p["at"]+=base-old["base"]
            if not p["reason"]:
                p["seq"]=seq
        batches.append(dict(id=name+("-after-decode" if name!=case and seq==1 else ""),
                            encoding=source["encoding"],points=points,repeat=False,route="collector",domain="m1-a"))
    require(len({p["event"] for b in batches[:2] for p in b["points"]})==3,"distinct correction key")
    return dict(group=case,domain="m1-a",roles=["m1a","m1b"],base=base,batches=batches,traces=[],
                history=dict(index=LOCK,book=b1["book"],summary=b1["summary"],direct=prev))


def freeze(plan,codec,out):
    for b in plan["batches"]:
        raw,keys=src.encode(b["points"],b["encoding"],codec)
        b.update(mapping=keys,wireSha=src.digest(raw),bytes=len(raw))
        with (out/(b["id"]+".wire")).open("xb") as f:
            f.write(raw)
    save(out/"book.json",plan)
    return rt.sha256_file(out/"book.json")


def decode_error(encoding,body):
    if encoding=="json":
        return json.loads(body)
    # Strict subset of google.rpc.Status: canonical code=INVALID_ARGUMENT and one message.
    require(body.startswith(b"\x08\x03\x12") and len(body)>=5,"missing protobuf status")
    length=0
    for offset,x in enumerate(body[3:8]):
        length|=(x&127)<<(offset*7)
        if x<128:
            msg=body[4+offset:]
            require(len(msg)==length,"status length")
            return dict(code=3,message=msg.decode("utf8"))
    raise ValueError("oversized length")


def transmit(t,a,b,s,codec,out):
    raw=(out/(b["id"]+".wire")).read_bytes()
    proof=t.guard(raw,b,codec,out)
    chk.check_presend_witness(proof)
    path=out/(b["id"]+".witness.json")
    save(path,proof)
    require(json.loads(path.read_bytes())==proof and proof["points"]==b["mapping"] and
            proof["witnessPassed"] and proof["firstDiskMappingPresent"],"edge presend")
    r=dict(batch=b["id"],wire=src.digest(raw),attempt=1,sent=t.d.now(),observed=[])
    s["delivery"].append(r)
    code,body=a.send(b,raw)
    r.update(http=code,responseSha=src.digest(body),ack=t.d.now())
    with (out/(b["id"]+".reply")).open("xb") as f:
        f.write(body)
    if code==400:
        require(b["id"] in CASES,"unclassified transport error")
        err=decode_error(b["encoding"],body)
        require(type(err.get("code")) is int and err["code"]==3 and isinstance(err.get("message"),str)
                and re.search(r"(?i)unmarshal|invalid character|parse.{0,40}(uint|number|float)|decode|readuint|bucketcounts",err["message"]),
                "missing decoder evidence")
        r["protocol"]="batch_decode_rejected"
    else:
        r["protocol"]=t.response(codec,code,body,b)
    return r


def execute(t,a,plan,s,codec,out):
    mixed,fixed,after=plan["batches"]
    receipts={}
    a._start_prom("edge-prom.log")
    initial=transmit(t,a,mixed,s,codec,out)
    blocked=initial["protocol"]=="batch_decode_rejected"
    chosen=after if blocked else fixed
    s["branch"]=dict(batchRejected=blocked,correction=chosen["id"],originalKeys=[p["event"] for p in mixed["points"]])
    histories={}
    for b in (mixed,chosen):
        record=initial if b is mixed else transmit(t,a,b,s,codec,out)
        missing=b is mixed and blocked
        for p in b["points"]:
            rows=a.lookup(p,0,not missing)
            record["observed"].append(dict(logicalKey=p["logical"],history=rows))
            histories[p["event"]]=rows
            if missing:
                require(rows==[],"decode leaked receipt")
                continue
            row=t.check_history(p,[],rows,False)
            require(row["receipt_id"] not in receipts and row["revision"]==b["points"][0]["seq"],"edge revision")
            receipts[row["receipt_id"]]=row
        state=record["state"]=a.get_adm("admin/m1/state?system=m1-a")
        require(type(state.get("revision")) is int and state["revision"]==(0 if missing else b["points"][0]["seq"]),
                "edge state")
        if b is mixed:
            stamp=b["points"][-1]["at"]
            t.sql_points(a,s,"RUN-005",stamp,{} if missing else {"demo":(1000,1,1000)})
            status,raw=io.exchange(a.trend_port,"/metrics",a.scrape)
            s["beforeCorrection"]=dict(http=status,raw=raw.decode(),at=t.d.now())
            require(status==200,"edge trend HTTP")
            if missing:
                require(not raw.strip(),"decode leaked rule inputs")
            else:
                t.check_trend(dict(plan,batches=[mixed]),raw.decode())
            observe.capture(a,plan,s,"before",int(not missing))
    for p in mixed["points"]+chosen["points"]:
        require(a.lookup(p,0,False)==histories[p["event"]],"late receipt drift")
    effective=dict(plan,batches=([chosen] if blocked else [mixed,chosen]))
    t.readback(a,effective,s)
    observe.capture(a,plan,s,"after",1 if blocked else 2)
    s["i006Exit"]=int(any(r["page"]!="VERIFIED" or r["rule"]!="VERIFIED" for r in s["observations"]))
    with (out/"i006.exit").open("x") as f:
        f.write(str(s["i006Exit"]))
    s["branch"]["brother"]="absent_after_batch_decode" if blocked else "committed_once"
    return effective,receipts


def audit_log(path,report):
    case=report["group"]
    blocked=report["branch"]["batchRejected"]
    lines=path.read_text(encoding="utf8",errors="strict").splitlines()
    dropped=[x.split("Dropped governed metric point ",1)[1] for x in lines if "Dropped governed metric point " in x]
    reason="INVALID_BUCKET_COUNT" if case=="json-negative" else "INVALID_HISTOGRAM_VALUE"
    require(len(dropped)==int(not blocked) and all(re.fullmatch(
        r"metric=gen_ai\.client\.operation\.duration, reason="+reason+r", reasonType=[A-Za-z]+",x)
        for x in dropped),"unexplained or unsafe rejection log")
    first=report["delivery"][0]
    bad,=[x for x in first["observed"] if x["logicalKey"]==case+"-bad"]
    ids=[row["receipt_id"] for row in bad["history"] if row["outcome"]=="REJECTED" and row["reason"]==reason]
    require(len(ids)==len(dropped),"log/receipt association")
    return dict(sha=rt.sha256_file(path),count=len(dropped),singleNegativeKey=bad["logicalKey"],
                logLines=[i for i,line in enumerate(lines,1) if "Dropped governed metric point " in line],
                receiptIds=ids,wire=first["wire"],reply=first["responseSha"],reason=None if blocked else reason,
                association="isolated single negative, not a key emitted by the logger")
