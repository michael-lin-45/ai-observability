"""I006 evidence for the authorized RUN-005 card and actual recording rule."""
import datetime as dt
import re
import time
import urllib.parse
from pathlib import Path

import m14_g3_observe as obs
from m14_g3_observe import d, rt, require, save


def page(report,path,q,model,start,end):
    require(report["login"]==200 and "error" not in report and len(report["views"])==2,"login/views")
    assets=report["served"]
    require("index.html" in assets and any(k.endswith(".js") for k in assets),"assets")
    root=obs.RELEASE/"frontend"
    for name,h in assets.items():
        p=root/name
        require(p.resolve().is_relative_to(root.resolve()) and rt.sha256_file(p)==h,"frozen page")
    right=dt.datetime.fromisoformat(q["to"]).astimezone(dt.timezone(dt.timedelta(hours=8)))
    for i,v in enumerate(report["views"]):
        require(v["reload"] is bool(i) and start<=v["start"]<=v["end"]<=end and v["network"],"navigation")
        require(rt.sha256_file(Path(str(path)+(".reload.png" if i else ".png")))==v["image"],"image")
        require("RUN-005" in v["title"] and "范围汇总未启用" in v["dom"] and
                re.search(r"最近已接收5分钟桶均值\s+833\.3\s*ms",v["dom"]) and "桶时间："+v["time"] in v["dom"]
                and list(map(int,re.findall(r"\d+",v["time"])))==[right.year,right.month,right.day,right.hour,right.minute,0],
                "rendered mean/time")
        for hit in v["network"]:
            req=hit["q"]
            require(hit["status"]==200 and type(hit["code"]) is int and hit["code"]==0 and
                    hit["meta"]["applied_systems"]==["m1-a"] and hit["meta"]["catalog_version"]=="2026-12-12.1" and
                    req.get("systemKey","m1-a")=="m1-a" and "RUN-005" in req["metricIds"] and req["step"]=="5m" and
                    all(d.when(req[k])==d.when(q[k]) for k in q),"viewer scope")
            row=hit["row"]
            pt,=row["points"]
            r=row["rangeSummary"]
            require(row["metricId"]=="RUN-005" and row["window"]=="5m" and row["source"]=="sql"
                    and row["status"]=="FRESH" and r["state"]=="NOT_ENABLED" and
                    all(r[k] is None for k in ("count","sum","value")),"viewer source")
            require(pt["tags"]=={"model":model} and pt["systemKey"]=="m1-a" and d.when(pt["timestamp"])==d.when(q["to"])
                    and (pt["count"],pt["sum"],pt["value"])==(3,2500,2500/3),"viewer bucket")


def rules(data,instance,model,after,start,end,first):
    require(data["query"]["status"]==data["rules"]["status"]=="success" and
            data["query"]["data"]["resultType"]=="matrix","rule response")
    group,=[g for g in data["rules"]["data"]["groups"] if g["name"]=="m1-committed"]
    require({r["name"] for r in group["rules"]}=={obs.RULE,obs.POINTS} and
            all(r["health"]=="ok" and not r.get("lastError") for r in group["rules"]),"rule health")
    by={}
    for item in data["query"]["data"]["result"]:
        labels=item["metric"]
        name=labels["__name__"]
        if name!=obs.POINTS:
            require(labels["job"]=="m1-committed" and labels["instance"]==instance,"rule target")
        if name!="up":
            require(labels["system_key"]=="m1-a","rule domain")
        mid=labels.get("metric_id")
        if name in (obs.RAW,obs.RULE):
            require(labels["model"]==model and labels["window"]=="5m" and
                    labels.get("gen_ai_token_type")=={"RUN-011":"input","RUN-012":"output"}.get(mid),"rule labels")
        key=(name,mid,labels.get("statistic"))
        values=[(round(ts*1000),float(x)) for ts,x in item["values"] if start<=round(ts*1000)<=end]
        if values:
            require(key not in by,"duplicate series")
            by[key]=values
    operands={("RUN-005",k):v for k,v in dict(count=3,sum=2500,value=2500/3,p50=750,p95=1000,p99=1000).items()}
    if after:
        operands.update({("RUN-011","value"):11,("RUN-012","value"):12})
    up=("up",None,None)
    count=(obs.POINTS,None,None)
    require(set(by)=={up,count}|{(name,*k) for k in operands for name in (obs.RAW,obs.RULE)},"series set")
    ts,n=by[count][-1]
    # A more recent scrape may arrive after the recording rule ran.
    eligible=[stamp for stamp,x in by[up] if stamp<=ts and x==1]
    require(eligible and all(x==1 for _,x in by[up]),"healthy scrape")
    raw=eligible[-1]
    require(n==(5 if after else 3) and first<=raw<=ts<first+300000 and
            raw<=d.when(group["lastEvaluation"])<=end,"phase time/points")
    for k,v in operands.items():
        require((raw,v) in by[obs.RAW,*k] and by[obs.RULE,*k][-1]==(ts,v),"recorded operands")
    return dict(scrape=raw,recorded=ts,points=n)


def capture(a,plan,s,label):
    first=plan["base"]+1000
    right=((first-1)//300000+1)*300000
    require(first+2000<=right,"split window")
    q={"from":d.iso(right-300000),"to":d.iso(right)}
    start=d.now()
    item=dict(start=start,phase=label,window=q)
    s["observations"].append(item)
    path=a.dir/(label+".page.json")
    try:
        result=obs.browser(a,path,q)
    except Exception:
        s["cleanupErrors"].append(dict(stage="viewer"))
        raise
    page(result,path,q,plan["model"],start,d.now())
    item["viewer"]=dict(operands=[3,2500],dom="833.3 ms",rangeSummary="NOT_ENABLED")
    for i in range(13):
        data=dict(rules=obs.http(a.prom_port,"rules"),query=obs.http(a.prom_port,
            "query?"+urllib.parse.urlencode({"query":obs.QUERY})))
        file=label+f".prom-{i}.json"
        save(a.dir/file,data)
        try:
            sample=rules(data,"127.0.0.1:"+str(a.trend_port),plan["model"],label=="after",start,d.now(),first)
            item.update(sample=sample,file=file,end=d.now())
            return
        except obs.chk.CheckerError as error:
            item.setdefault("pending",[]).append(str(error))
            if i==12:
                raise
            time.sleep(3)
