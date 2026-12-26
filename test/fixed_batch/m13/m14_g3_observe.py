"""Bind RUN-005 browser and recording rule observations to a single live delivery phase."""
import datetime as dt
import json
from pathlib import Path
import re
import subprocess
import time
import urllib.parse
import urllib.request

import m13_runtime as rt
import m13_checkers as chk
import m14_g2_delta as d
from m14_g2_contract import require
from m14_g1_cache import RELEASE,save

PAGE=Path(__file__).with_name("g3_page.cjs")
RAW="workbuddy_committed_window"
RULE="workbuddy:metric:window_value"
POINTS="workbuddy:committed:points"
QUERY='{__name__=~"up|workbuddy_committed_window|workbuddy:metric:window_value|workbuddy:committed:points",job=~"m1-committed|"}[2m]'


def http(port,path):
    with urllib.request.build_opener(urllib.request.ProxyHandler({})).open(
            "http://127.0.0.1:"+str(port)+"/api/v1/"+path,timeout=5) as res:
        return json.load(res)


def browser(a,path,q):
    cmd=["node",str(PAGE),str(path),str(RELEASE/"frontend"),str(a.http_port),str(a.ui_port)]
    with path.with_suffix(".log").open("xb") as f:
        result=subprocess.run(cmd,input=json.dumps(dict(q,user=list(a.rd_cred))).encode(),stdout=f,
                              stderr=subprocess.STDOUT,timeout=100)
    require(result.returncode==0 and rt.wait_port_closed(a.ui_port),"UI exit")
    return json.loads(path.read_bytes())


def check_page(report,path,q,n,start,end):
    require(report["login"]==200 and "error" not in report and len(report["views"])==2,"viewer login/views")
    assets=report["served"]
    require("index.html" in assets and any(k.endswith(".js") for k in assets),"missing frozen assets")
    for key,sha in assets.items():
        p=RELEASE/"frontend"/key
        require(p.resolve().is_relative_to((RELEASE/"frontend").resolve()) and rt.sha256_file(p)==sha,"asset mismatch")
    when=dt.datetime.fromisoformat(q["to"]).astimezone(dt.timezone(dt.timedelta(hours=8)))
    for i,v in enumerate(report["views"]):
        require(v["reload"] is bool(i) and start<=v["start"]<=v["end"]<=end,"navigation time")
        require("RUN-005" in v["title"] and "最近已接收5分钟桶均值" in v["dom"] and
                rt.sha256_file(Path(str(path)+(".reload.png" if i else ".png")))==v["image"],"empty or wrong page")
        require(v["network"],"missing page network")
        for hit in v["network"]:
            request=hit["q"]
            require(hit["status"]==200 and type(hit["code"]) is int and hit["code"]==0 and
                    hit["meta"]["applied_systems"]==["m1-a"] and hit["meta"]["catalog_version"]=="2026-12-12.1"
                    and request.get("systemKey","m1-a")=="m1-a" and "RUN-005" in request["metricIds"] and
                    request["step"]=="5m" and all(d.when(request[k])==d.when(q[k]) for k in ("from","to")),"page window")
            row=hit["row"]
            require(row["source"]=="sql" and row["metricId"]=="RUN-005" and row["window"]=="5m","page source")
            if n:
                pt,=row["points"]
                require(row["status"]=="FRESH" and pt["tags"]=={"model":"demo"} and pt["systemKey"]=="m1-a"
                        and d.when(pt["timestamp"])==d.when(q["to"]) and
                        (pt["count"],pt["sum"],pt["value"])==(n,1000*n,1000),"page operands")
                require(re.search(r"最近已接收5分钟桶均值\s+1,?000(?:\.0+)?\s*ms",v["dom"])
                        and "桶时间："+v["time"] in v["dom"] and
                        list(map(int,re.findall(r"\d+",v["time"])))==[when.year,when.month,when.day,when.hour,when.minute,0],
                        "page rendered value/time")
            else:
                require(row["status"]=="NO_DATA" and not row["points"] and "桶时间缺数" in v["dom"],"page missing data")


def check_rules(data,instance,n,start,end,first):
    require(data["query"]["status"]==data["rules"]["status"]=="success" and
            data["query"]["data"]["resultType"]=="matrix","Prometheus response")
    groups=data["rules"]["data"]["groups"]
    group,=[g for g in groups if g["name"]=="m1-committed"]
    require({r["name"] for r in group["rules"]}=={RULE,POINTS} and
            all(r["health"]=="ok" and not r.get("lastError") for r in group["rules"]),"rule health")
    last=d.when(group["lastEvaluation"])
    by={}
    for series in data["query"]["data"]["result"]:
        tags=series["metric"]
        name=tags["__name__"]
        if name!=POINTS:
            require(tags["instance"]==instance and tags["job"]=="m1-committed","rule source")
        key=(name,tags.get("statistic"))
        if name!="up":
            require(tags["system_key"]=="m1-a","rule scope")
        if name in (RAW,RULE):
            require(tags["model"]=="demo" and tags["metric_id"]=="RUN-005" and tags["window"]=="5m","rule labels")
        values=[(round(ts*1000),float(val)) for ts,val in series["values"] if start<=round(ts*1000)<=end]
        if values:
            require(key not in by,"duplicate rule series")
            by[key]=values
    up=by["up",None]
    require(all(v==1 for _,v in up) and first<=up[0][0]<first+300000 and up[0][0]<=last<=end,"scrape interval")
    if not n:
        require(len(by)==1,"unexpected sample")
        return dict(scrape=up[0][0],evaluation=last)
    expected={"count":n,"sum":1000*n,"value":1000,"p50":500,"p95":950,"p99":990}
    require(set(by)=={("up",None),(POINTS,None)}|{(name,k) for name in (RAW,RULE) for k in expected},"rule population")
    raw=by[RAW,"count"][0][0]
    rule=by[RULE,"count"][-1][0]
    require(raw in [ts for ts,_ in up] and raw<=rule<=end and rule<first+300000 and
            by[POINTS,None][-1]==(rule,n),"rule timing/cardinality")
    for k,value in expected.items():
        require((raw,value) in by[RAW,k] and by[RULE,k][-1]==(rule,value),"rule operand "+k)
    return dict(scrape=raw,evaluation=rule)


def capture(a,plan,s,label,n):
    first=plan["batches"][0]["points"][0]["at"]
    right=(first//300000+1)*300000
    require(all(right-300000<p["at"]<=right for b in plan["batches"] for p in b["points"]),"split point window")
    q={"from":d.iso(right-300000),"to":d.iso(right)}
    start=d.now()
    record=dict(start=start,window=q,count=n,phase=label)
    s.setdefault("observations",[]).append(record)
    path=a.dir/(label+".page.json")
    try:
        page=browser(a,path,q)
    except Exception:
        s["cleanupErrors"].append(dict(stage="viewer"))
        raise
    try:
        check_page(page,path,q,n,start,d.now())
        record["page"]="VERIFIED"
    except Exception as exc:
        record["page"]="BLOCKED"
        record["pageError"]=str(exc)[:90] if isinstance(exc,chk.CheckerError) else type(exc).__name__
    for i in range(13):
        try:
            data=dict(rules=http(a.prom_port,"rules"),query=http(a.prom_port,"query?"+urllib.parse.urlencode({"query":QUERY})))
            save(a.dir/(label+f".prom-{i}.json"),data)
            end=d.now()
            result=check_rules(data,"127.0.0.1:"+str(a.trend_port),n,start,end,first)
            record.update(rule="VERIFIED",sample=result,file=label+f".prom-{i}.json")
            break
        except Exception as exc:
            record.setdefault("pending",[]).append(str(exc)[:90] if isinstance(exc,chk.CheckerError) else type(exc).__name__)
            if i<12:time.sleep(3)
    else:
        record["rule"]="BLOCKED"
    record["end"]=d.now()
