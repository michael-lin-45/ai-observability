"""Independent G3 logical book and OTLP preparation. No network, DB or service launch."""
import base64
import bisect
import hashlib
import json
import subprocess
from pathlib import Path

import run_m14_g1_fixed_pages as g
from m14_g2_contract import require
from m14_g1_cache import RELEASE, save
import run_m13_b2_online as b2
import sampling_vectors
import vectors

HERE=Path(__file__).resolve().parent
CODEC=HERE/"G3Wire.java"
GROUPS=("paths","four","app","partial","integer","buckets","duration","cumulative","sampling")
MID={"in":"RUN-011","out":"RUN-012","req":"REL-016","ms":"RUN-005"}
NEG="MONOTONIC_COUNTER_NEGATIVE"
UNIT="UNIT_MISMATCH"
BAD="INVALID_BUCKET_COUNT"
ATTR=b2.ALLOWED_PRESEND_FIELDS
HIST=Path("D:/m14obs/m14-r2a-20261224/runs/g3-admission-2")
BOUNDS=[5,10,25,50,100,200,500,1000,2000,5000,10000,30000,60000]
digest=lambda raw:hashlib.sha256(raw).hexdigest()


def canonical(obj):
    return json.dumps(obj,sort_keys=True,allow_nan=False,separators=(",",":")).encode()


def refs():
    return [g.groups.locked(p,h) for p,h in [
        (Path(vectors.__file__),"e5bde0284e95dd2e0b30c95350f81873ce9a092063f8b3cf8fbcb004d9a656fe"),
        (Path(sampling_vectors.__file__),"2f3a5fd447b824d268c481ffb814a0b5c2266c8bc453c9d57061e1d3880307fe"),
        (HIST/"g3_summary.json","f2e209f12a85a5b9b3cc14f52bbe13e92e0d6c44be3260ae4e84661a788b8f0e"),
        (HIST/"g3-live.log","83dd9187ce93ff06f68240c7da02d4b39b5f371dc6c0b82b6ecd4496707495c0"),
        (HIST.parent/"g4-tx-recovery/response_boundaries.json","a02b936bd52943b8bdad77968623a6746e576bd70a47e02d0ebb7024a1542622"),
        (Path("D:/m11obs/dual.py"),"0ca555bbff04b76218759a3a21612009d34fcd6e42e6299b4a254e175faec929"),
        (Path("D:/m11obs/neg.out"),"3b600edc3388f543ded93f8099bb20c97401a716955a4e7b6ab5eb6347ae2c21"),
        (g.groups.D/"D-input-index.json","a3b2d9c7347a7cf9cdac605ffe84b2090969b97f43dc2737590c50a3a7565689"),
        (g.groups.D/"D-source-ledger.json","775703a2ccc712fe2c6e9dd06afb9f1a37dbc4851bf2ebe50c8af9c8b02d3b57")]]


class Codec:
    """Short-lived local stdin codec using the pinned Java OTLP classes, never an endpoint."""
    def __init__(self,out):
        self.out=out
        self.child=None

    def __enter__(self):
        self.err=(self.out/"codec.log").open("xb")
        try:
            self.child=subprocess.Popen([g.rt.JAVA_EXE,"-cp",g.rt.wire_cp(),str(CODEC)],cwd=self.out,
                    env=g.rt.isolated_env(),stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=self.err)
        except Exception:
            self.err.close()
            raise
        return self

    def __exit__(self,*exc):
        try:
            self.child.stdin.close()
            try:
                code=self.child.wait(timeout=15)
            except subprocess.TimeoutExpired:
                self.child.kill()
                self.child.wait()
                raise
            require(code==0,"codec exit")
        finally:
            self.child.stdout.close()
            self.err.close()

    def call(self,method,data):
        self.child.stdin.write(method.encode()+b" "+data+b"\n")
        self.child.stdin.flush()
        line=self.child.stdout.readline()
        require(line.endswith(b"\n"),"codec failed "+method)
        return line.rstrip()


def book(group,base,first="direct"):
    require(group in GROUPS and type(base) is int and base>0,"group/clock")
    require(first=="direct" or (group in ("paths","four","app") and first=="collector") or
            (group=="app" and first in ("direct-proto","collector-proto")),"invalid comparison")
    plan=dict(group=group,domain="m1-a",base=base,sources=refs(),batches=[],traces=[],roles=["m1a","m1b"],
              first=first)
    if group in ("duration","cumulative"):
        plan["roles"]=["m1a"]
    counters={"m1a":0,"m1b":0}
    def point(key,kind,value,reason="",writer="m1a",**opts):
        seq=90000+sum(len(b["points"]) for b in plan["batches"])+len(seen)+1
        if not reason:
            counters[writer]+=1
            seq=counters[writer]
        event=opts.pop("event",key)
        req=opts.pop("request",key)
        stamp=opts.pop("at",base+(len(seen)+1)*200)
        seen.append(key)
        return dict(logical=key,producer=writer,event=event,seq=seq,request=req,ordinal=0,version=1,
                    metric=MID[kind],kind=kind,value=value,at=stamp,reason=reason,options=opts)

    def submit(name,points,enc="json",route="direct",repeat=False,signal="metrics"):
        plan["batches"].append(dict(id=name,encoding=enc,route=route,points=points,repeat=repeat,signal=signal))
    seen=[]
    if group=="sampling":
        plan["members"]=["admit-%03d"%i for i in range(200)]
        for n,keep in enumerate((200,20,0)):
            start=base+n*300000
            ledger,_,traces=sampling_vectors.sample_group(n,start-20000*n)
            spans=traces["resourceSpans"][0]["scopeSpans"][0]["spans"]
            for node,writer in enumerate(("m1a","m1b")):
                batch="s%d-%s"%(n,writer)
                rows=[]
                for i in range(node,200,2):
                    trace,stamp,val,retained=ledger[i]
                    key=plan["members"][i]
                    require(retained==(i<keep) and val==1,"sampling input")
                    rows.append(point(key,"req",1,writer=writer,event=f"s{n}-{key}",request=f"s{n}-{key}",
                                      at=stamp,trace=trace if retained else None))
                submit(batch,rows)
                submit(batch+"-again",rows,repeat=True)
                if n==0:
                    submit("auth-"+writer,[point("denied-"+writer,"req",1,"HTTP_401",writer)])
                pairs=[sp for sp in spans if sp["traceId"] in {x["options"]["trace"] for x in rows}]
                if pairs:
                    plan["traces"].append(dict(batch=batch,producer=writer,spans=pairs))
        return plan
    if group=="paths":
        vector=[("in",7),("out",3),("in",5),("out",1),("req",1),("req",1),("ms",1250),("ms",250),("ms",1000)]
        for n,enc in enumerate(("json","proto")):
            label="legal"+str(n)
            rows=[point(label+"-"+str(i),k,v,model=label,unit="s" if i==7 else None,
                        at=base+1000*(n*5+[1,1,2,2,1,2,1,2,3][i])) for i,(k,v) in enumerate(vector)]
            for j,r in enumerate(rows[:6]):
                r["request"]=label+"-request-"+str([1,1,2,2,1,2][j])
            submit(label,rows,enc)
            submit(label+"-dual",rows,enc,"collector",True)
    elif group=="cumulative":
        plan["series"]={"trusted":[[1,5],[2,8]],"restart":[[3,2],[4,4]],"unknown":[[5,5],[6,8]],
                        "late":[[9,9],[8,6],[10,4],[11,10]],"gap":[[12,2],[615,9],[616,12]]}
        for name,series in plan["series"].items():
            for t,v in series:
                submit(name+str(t),[point(name+str(t),"in",v,"CUMULATIVE_DECREASE" if t==10 else "",
                   at=base+t*1000,model=name,cumulative=True,start=0 if name=="unknown" else
                   base+(2000 if name=="restart" else 0))])
    elif group=="duration":
        samples=[1250,250,1000]
        def histogram(values):
            bins=[0]*(len(BOUNDS)+1)
            for value in values:
                bins[bisect.bisect_left(BOUNDS,value)]+=1
            return dict(count=len(values),bins=bins,bounds=BOUNDS)
        for n,count in enumerate((1,2,3,3)):
            submit("cum"+str(n),[point("cum"+str(n),"ms",sum(samples[:count]),cumulative=True,
                   start=base,model="cumulative",**histogram(samples[:count]))])
        for n,v in enumerate([1250,250,1000]):
            submit("delta"+str(n),[point("delta"+str(n),"ms",v,unit="s" if n==1 else "ms",model="delta",**histogram([v]))])
        submit("empty",[point("empty","ms",0,"EMPTY",model="empty",**histogram([]))])
    else:
        for enc in ("json","proto"):
            prefix=enc+"-"
            def p(key,*a,**kw):
                return point(prefix+key,*a,**kw)
            batches=[]
            if group=="four":
                batches=[("original",[p("lat","ms",1250),p("old-in","in",11,UNIT,unit="tok"),
                          p("old-out","out",12,UNIT,unit="tok"),p("old-name","req",1,"UNMAPPED",name="dify.request.count")]),
                         ("fixed",[p("lat-fixed","ms",1250),p("input","in",11),p("output","out",12),p("count","req",1)])]
            elif group=="partial":
                batches=[("two-one",[p("v1","req",1),p("v2","req",1),p("bad","req",-3,NEG)])]
            elif group=="integer":
                batches=[("numbers",[p("neg","in",-1,NEG),p("fraction","in",1.5,"COUNT_SAFE_INTEGER_REQUIRED"),
                           p("unsafe","in",9007199254740993,"METRIC_NUMBER_STORAGE_PRECISION_UNSUPPORTED"),
                           p("missing","in",13,"UNMAPPED",noDirection=True),p("zero","in",0)])]
            elif group=="app":
                if enc=="proto":
                    continue
                good=[point("app-in","in",7,request="app"),point("app-count","req",1,request="app")]
                conflict=dict(good[0],logical="app-conflict",reason="POINT_CONFLICT",value=19)
                mixed=[point("app-out","out",3,request="app"),point("app-time","ms",-1,"CLOCK_SKEW_NEGATIVE_DURATION"),conflict]
                for label,items in [("one",good),("two",mixed)]:
                    for route,encoding in [("direct","json"),("collector","json"),("direct","proto"),("collector","proto")]:
                        submit(label+"-"+route+"-"+encoding,items,encoding,route,route!="direct" or encoding!="json")
            elif group=="buckets":
                cases=[("sum",BAD,dict(bins=[5,0])),("negative",BAD,dict(bins=[-1,2])),
                       ("short","INVALID_BUCKET_SHAPE",dict(bins=[1])),
                       ("duplicate","INVALID_BUCKET_BOUND",dict(bounds=[1000,1000],bins=[1,0,0])),
                       ("nan","INVALID_HISTOGRAM_VALUE",dict(nonfinite=True))]
                for tag,reason,opts in cases:
                    if tag=="negative" and enc=="proto":
                        plan["unencodable"]="OTLP bucket_counts is uint64; no signed negative bucket in protobuf"
                        tag,opts="uint-overflow",dict(bins=[18446744073709551615,2])
                    batches.append((tag,[p(tag+"-ok","ms",1000),p(tag+"-bad","ms",1000,reason,**opts)]))
                    batches.append((tag+"-correct",[p(tag+"-fixed","ms",1000)]))
            for label,items in batches:
                if group=="four" and label=="fixed":
                    for item in items[1:]:
                        item["request"]=prefix+"fixed-request"
                submit(prefix+label,items,enc)
                if group!="partial" and not (group=="buckets" and label in ("negative","nan")):
                    submit(prefix+label+"-dual",items,enc,"collector",True)
    if first!="direct":
        # Each first route is run in a different, exclusive database. Do not re-key its copies.
        width=4 if group=="app" else 2
        for i in range(0,len(plan["batches"]),width):
            chunk=plan["batches"][i:i+width]
            offset={"collector":1,"direct-proto":2,"collector-proto":3}[first]
            chunk=chunk[offset:]+chunk[:offset]
            for n,b in enumerate(chunk):
                b["repeat"]=n!=0
            plan["batches"][i:i+width]=chunk
    return plan


def payload(point):
    p=point
    opts=p["options"]
    kind=p["kind"]
    r=b2.make_metric_row(p["producer"],p["seq"],p["event"],p["request"],p["value"],
                         dict(req="req",ms="timer",**{"in":"input","out":"output"})[kind],p["at"])
    m=r["scopeMetrics"][0]["metrics"][0]
    m["name"]=opts.get("name",m["name"])
    m["unit"]=opts.get("unit") or m["unit"]
    data=m.get("sum",m.get("histogram"))
    row=data["dataPoints"][0]
    if opts.get("cumulative"):
        # The native series identity includes every attribute. A per-event label would split the baseline.
        row["attributes"]=[a for a in row["attributes"] if not a["key"].startswith("obs.m1.")]
        data["aggregationTemporality"]=2
        row["startTimeUnixNano"]=str(opts["start"]*10**6)
    if opts.get("model"):
        for a in row["attributes"]:
            if a["key"]=="gen_ai.request.model":
                a["value"]["stringValue"]=opts["model"]
    if opts.get("noDirection"):
        row["attributes"]=[a for a in row["attributes"] if a["key"]!="gen_ai.token.type"]
    if kind=="ms":
        scale=1000 if m["unit"]=="s" else 1
        row.update(count=str(opts.get("count",1)),sum="NaN" if opts.get("nonfinite") else p["value"]/scale,
                   bucketCounts=list(map(str,opts.get("bins",[1,0] if p["value"]<=1000 else [0,1]))),
                   explicitBounds=[b/scale for b in opts.get("bounds",[1000])])
    elif type(p["value"]) is float:
        row.pop("asInt")
        row["asDouble"]=p["value"]
    return r


def attrs(raw):
    items={a["key"]:a["value"]["stringValue"] for a in raw}
    require(len(items)==len(raw) and set(items)<=ATTR,"attribute allowlist")
    return items


def inspect(raw,points):
    require(len(raw["resourceMetrics"])==len(points),"wire cardinality")
    mapped=[]
    for i,(rm,p) in enumerate(zip(raw["resourceMetrics"],points,strict=True)):
        resource=attrs(rm["resource"]["attributes"])
        scope,=rm["scopeMetrics"]
        m,=scope["metrics"]
        data=m.get("sum",m.get("histogram"))
        row,=data["dataPoints"]
        tags=attrs(row["attributes"])
        require(resource=={"service.name":p["producer"],"producer.id":p["producer"]},"writer")
        if p["options"].get("cumulative"):
            require(not any(k.startswith("obs.m1.") for k in tags),"series split")
            key=[p["producer"],tags["gen_ai.request.model"],row["startTimeUnixNano"],row["timeUnixNano"]]
        else:
            require([tags["obs.m1."+k] for k in ("event","request","sequence","version","size","ordinal")]==
                    [p["event"],p["request"],str(p["seq"]),"1","1","0"],"delivery identity")
            key=tags["obs.m1.event"]
        require(int(row["timeUnixNano"])==p["at"]*10**6,"time")
        expected=payload(p)
        require(expected==rm,"wire fields")
        mapped.append(dict(position=i,logicalKey=p["logical"],transportKey=key,
            producer=resource["producer.id"],request=tags.get("obs.m1.request"),sequence=p["seq"],
            ordinal=p["ordinal"],version=p["version"],pointSha=digest(canonical(rm))))
    return mapped


def encode(items,encoding,codec):
    obj=dict(resourceMetrics=[payload(p) for p in items])
    raw=canonical(obj)
    require(not any(x.encode() in raw for x in b2.RESTRICTED_SENTINELS),"restricted field")
    if encoding=="proto":
        buf,decoded=codec.call("write",raw).split(b" ",1)
        raw=base64.b64decode(buf,validate=True)
        obj=json.loads(decoded)
    else:
        obj=json.loads(raw)
    return raw,inspect(obj,items)


def check_book(plan):
    group=plan["group"]
    batches=plan["batches"]
    expected={"paths":(4,36,18),"four":(8,32,10),"partial":(2,6,4),"integer":(4,20,2),
              "buckets":(37,54,20),"duration":(8,8,7),"cumulative":(13,13,12),"sampling":(14,1202,600),
              "app":(8,20,3)}
    points=[p for b in batches for p in b["points"]]
    first=[p for b in batches if not b["repeat"] for p in b["points"] if not p["reason"]]
    require((len(batches),len(points),len(first))==expected[group] and
            len({(p["producer"],p["event"]) for p in first})==len(first),"independent denominator")
    require(len({b["id"] for b in batches})==len(batches) and plan["domain"]=="m1-a","batch domain")
    for producer in ("m1a","m1b"):
        seq=[p["seq"] for p in first if p["producer"]==producer]
        require(seq==list(range(1,len(seq)+1)),"producer continuity")
    for i,b in enumerate(batches):
        if b["repeat"]:
            require(any(not prior["repeat"] and prior["points"]==b["points"] for prior in batches[:i]),"rekeyed copy")
    if group=="app":
        for start,labels in [(0,["app-in","app-count"]),(4,["app-out","app-time","app-conflict"])]:
            part=batches[start:start+4]
            paths=["direct","collector","direct-proto","collector-proto"]
            pivot=paths.index(plan["first"])
            require([b["route"]+("-proto" if b["encoding"]=="proto" else "") for b in part]==paths[pivot:]+paths[:pivot]
                and all([p["logical"] for p in b["points"]]==labels for b in part),"app paths")
        a,b=batches[0]["points"][0],batches[4]["points"][-1]
        require(dict(a,value=19,logical="app-conflict",reason="POINT_CONFLICT")==b and a["value"]==7,"actual conflict")
    if group=="paths":
        # Derive the point order from dual.py's two original legal payloads, without the added delivery labels.
        for i,enc in enumerate(("json","proto")):
            b,copy=batches[i*2:i*2+2]
            label="legal"+str(i)
            original=json.loads(vectors.payload("m1a",label,(plan["base"]+i*5000)*10**6))
            metrics=original["resourceMetrics"][0]["scopeMetrics"][0]["metrics"]
            rows=[(m["name"],m["unit"],r) for m in metrics for r in (m.get("sum") or m["histogram"])["dataPoints"]]
            require(b["encoding"]==copy["encoding"]==enc and b["route"]==plan["first"]
                    and {b["route"],copy["route"]}=={"direct","collector"}
                    and b["wireSha"]==copy["wireSha"],"dual routes")
            for n,(p,orig) in enumerate(zip(b["points"],rows,strict=True)):
                m=payload(p)["scopeMetrics"][0]["metrics"][0]
                r=(m.get("sum") or m["histogram"])["dataPoints"][0]
                r["attributes"]=[a for a in r["attributes"] if not a["key"].startswith("obs.m1.")]
                require(p["logical"]==p["event"]==f"{label}-{n}" and (m["name"],m["unit"],r)==orig,"dual source")
    if group=="sampling":
        for i,keep in enumerate((200,20,0)):
            cohort=[p for p in first if p["event"].startswith(f"s{i}-")]
            require(len(cohort)==200,"sampling denominator")
            for p in cohort:
                j=int(p["logical"].split("-")[1])
                require(p["producer"]==("m1a","m1b")[j%2] and p["event"]==f"s{i}-admit-{j:03d}"
                        and p["at"]==plan["base"]+i*300000+(j+1)*100 and p["value"]==1 and
                        p["options"]["trace"]==(f"{200*i+j+1:032x}" if j<keep else None),"sampling ledger")


def trace_guard(plan,trace,raw):
    """Rebuild every allowed span field from the admission ledger before sending."""
    writer=trace["producer"]
    batch,=[b for b in plan["batches"] if b["id"]==trace["batch"] and not b["repeat"]]
    expected=[]
    for p in batch["points"]:
        require(p["producer"]==writer and writer in ("m1a","m1b"),"span writer")
        tid=p["options"]["trace"]
        if tid is None:
            continue
        seq=int(tid,16)
        root=dict(traceId=tid,spanId=f"{seq*2:016x}",kind=2,name="request",status=dict(code=1),
                  startTimeUnixNano=str((p["at"]-100)*10**6),endTimeUnixNano=str(p["at"]*10**6))
        child=dict(root,spanId=f"{seq*2+1:016x}",kind=3,name="child",parentSpanId=root["spanId"])
        expected.extend([root,child] if seq%2 else [child,root])
    resource=dict(attributes=[dict(key=k,value=dict(stringValue=writer)) for k in ("service.name","producer.id")])
    allowed=dict(resourceSpans=[dict(resource=resource,scopeSpans=[dict(scope=dict(name="m1"),spans=expected)])])
    require(expected and raw==canonical(allowed) and digest(raw)==trace["wireSha"],"trace field or value")
    return dict(producer=writer,scope="m1",count=len(expected),fields=sorted(set().union(*(set(s) for s in expected))),
                expectedSha=digest(canonical(allowed)),traceIds=sorted({s["traceId"] for s in expected}))


def freeze(plan,codec,output):
    for b in plan["batches"]:
        raw,keys=encode(b["points"],b["encoding"],codec)
        b.update(wireSha=digest(raw),mapping=keys,domain=plan["domain"],bytes=len(raw))
        with (output/(b["id"]+".wire")).open("xb") as f:
            f.write(raw)
    for trace in plan["traces"]:
        producer=trace["producer"]
        obj=dict(resourceSpans=[dict(resource=dict(attributes=[vectors.attribute(k,producer)
                   for k in ("service.name","producer.id")]),scopeSpans=[dict(scope=dict(name="m1"),spans=trace["spans"])])])
        raw=canonical(obj)
        trace["wireSha"]=digest(raw)
        with (output/(trace["batch"]+".traces")).open("xb") as f:
            f.write(raw)
    check_book(plan)
    save(output/"book.json",plan)
    return g.rt.sha256_file(output/"book.json")
