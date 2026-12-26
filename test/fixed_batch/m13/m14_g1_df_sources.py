"""Review 25. Immutable DF inputs and controlled, request-level projections."""
import copy
import hashlib
import json
from pathlib import Path
import m14_g1_groups as src
import m14_g2_delta as d
from m14_g2_contract import require

LOCK=Path("D:/m14obs/m14-r3-05-20261224-ag11b/A/inputs02/df.json")
START=d.when(src.START)
MID=START+d.STEP
END=MID+d.STEP
TOTALS=[1292,975,1315,1216,1164,1284,1049,1198]


def source():
    ref=src.locked(LOCK,"829aecc150cfe13c5370cae29c97a9485763cd09d8a25c4af37f13518d6462af")
    old=json.loads(LOCK.read_bytes())
    require(old==src.plan("df"),"DF original/reconstruction")
    lines=src.base.DF_MD.read_text(encoding="utf8").splitlines()
    calls={}
    members=[]
    for n,line in enumerate(lines[10:18],1):
        key,ids,main,a,title,b,total,detail,_,_=map(str.strip,line.strip("|").split("|"))
        require(key=="chat-"+str(n) and int(total)==TOTALS[n-1],"row membership")
        for role,receipt,pair in (("main",main,a),("naming",title,b)):
            x,y=map(int,pair.split("/"))
            item=dict(turn=key,role=role,input=x,output=y)
            require(receipt not in calls and old["calls"][receipt]==item,"direction identity")
            calls[receipt]=dict(item,line=n+10,ids=ids,lineSha256=hashlib.sha256(line.encode()).hexdigest())
        members.append(dict(key=key,ids=ids,main=main,title=title,subsets=detail,accepted=True,
                            outcome="success",total=int(total)))
    require(len(calls)==16 and len({m["ids"] for m in members})==8,"distinct source identities")
    return [ref]+old["sources"],calls,members,old["mixed"]


def prepare(group):
    require(group in ("chain","cohort"),"group")
    refs,calls,main,mixed=source()
    chain=group=="chain"
    rows=[]
    def emit(key,kind,n,amount,late=False,second=False):
        at=(MID if second else START)+5000*n
        name=key+"-"+kind
        row=d.event("m1a",len(rows)+1,name+("-v2" if late else ""),at,kind,amount,key)
        if late:
            row.update(replaces=name,prior=1,source_version=2)
        rows.append(row)
        return row["event_id"]
    for n,m in enumerate(main,1):
        key=m["key"]
        emit(key,"req",n,1)
        original=calls[m["main"]]
        title=calls[m["title"]]
        for kind in ("input","output"):
            event=emit(key,kind,n,original[kind]+(0 if chain else title[kind]))
            original[kind+"Event"]=event
            if not chain:
                title[kind+"Event"]=event
    later=[]
    for n,x in enumerate(mixed,1):
        key=("mixed-" if chain else "zero-")+str(n)
        record=dict(key=key,accepted=True,outcome="failure" if n==5 else "success")
        emit(key,"req",n,1,second=True)
        if chain:
            record.update(original=x,line=39+n,usageAuthority="no common-cohort proof")
        else:
            record.update(synthetic=True,modelCalled=False,verifiedInput=0,verifiedOutput=0,
                          receipts=[emit(key,k,n,0,second=True) for k in ("input","output")])
        later.append(record)
    if chain:
        for n,m in enumerate(main,1):
            title=calls[m["title"]]
            for kind in ("input","output"):
                title[kind+"Event"]=emit(m["key"],kind,n,calls[m["main"]][kind]+title[kind],late=True)
    cut=30 if chain else 41
    first,second=rows[:cut],rows[cut:]
    rejected=d.event("m1b",1,"not-accepted",MID+50000,"req",0,"not-accepted")
    inputs=dict(group=group,cases=["PLT-TC-007","APP-TC-040","PLT-TC-008","APP-TC-047"] if chain
                else ["PLT-TC-008","APP-TC-047"],sources=refs,calls=calls,main=main,second=later,
                clock="controlled UTC, one timestamp per request; original absolute times not asserted",
                first=first,update=second,negativeControl=rejected,
                windows={key:src.window("m1-a",d.iso(a),d.iso(b)) for key,a,b in
                         (("chat",START,MID),("later",MID,END),("union",START,END))})
    if chain:
        inputs.update(replay=[r["event_id"] for r in reversed(second)],independent=d.event(
            "m1b",2,"independent-title",START+5000,"input",calls[main[0]["title"]]["input"],"chat-1"),
            changed=dict(second[0],amount=second[0]["amount"]+1))
    else:
        require(second[0]["event_id"]=="zero-6-output","missing member")
    return inputs


def preflight(group):
    p=prepare(group)
    baseline=prepare(group)
    require(p==baseline,"unstable input")
    negative=[]
    edits={
        "receipt reused":lambda a:a["main"][0].update(title=a["main"][1]["title"]),
        "swapped direction":lambda a:a["calls"][a["main"][0]["main"]].update(output=357),
        "extra accepted title":lambda a:a["first"].append(a["first"][0]),
        "missing request":lambda a:a["main"].pop(),
        "wrong cohort":lambda a:a["second"].__setitem__(0,a["main"][0]),
        "failure hidden":lambda a:a["second"][4].update(outcome="success"),
        "count unaccepted":lambda a:a["negativeControl"].update(amount=1),
        "wrong time":lambda a:a["first"][0].update(endNs=END*10**6),
    }
    if group=="chain":
        edits.update({"wrong predecessor":lambda a:a["update"][0].update(replaces="chat-2-input"),
                      "title new request":lambda a:a["update"][0].update(request="title-1"),
                      "wrong version":lambda a:a["update"][0].update(source_version=1),
                      "forward replay":lambda a:a["replay"].reverse(),
                      "mixed as zero":lambda a:a["second"][4].update(verifiedInput=0,verifiedOutput=0)})
    else:
        edits.update({"missing direction suppressed":lambda a:a["first"].extend(a["update"]),
                      "unsupported zero":lambda a:a["second"][2].pop("verifiedOutput"),
                      "cross-group":lambda a:a["update"][0].update(request="mixed-6")})
    for name,edit in edits.items():
        alt=copy.deepcopy(p)
        edit(alt)
        try:
            validate(alt,baseline)
        except ValueError as e:
            negative.append(dict(name=name,reason=str(e)))
        else:
            raise RuntimeError(name)
    validate(p,baseline)
    return p,negative


def validate(plan,baseline):
    require(plan==baseline,"locked plan mismatch")
    rows=plan["first"]+plan["update"]
    require([r["seq_no"] for r in rows]==list(range(1,len(rows)+1))
            and len({r["event_id"] for r in rows})==len(rows),"event identity")
    index={r["event_id"]:r for r in rows}
    for m in plan["main"]:
        for direction in ("input","output"):
            a,b=[plan["calls"][m[k]] for k in ("main","title")]
            event=index[b[direction+"Event"]]
            require(event["amount"]==a[direction]+b[direction] and event["request"]==m["key"]
                    and event["metric"]==d.METRIC[direction],"per-call cumulative projection")
            if plan["group"]=="chain":
                old=index[event["replaces"]]
                require(old["event_id"]==a[direction+"Event"] and old["amount"]==a[direction]
                        and old["endNs"]==event["endNs"] and old["metric"]==event["metric"],"predecessor")
    require(len({r["request"] for r in rows if r["metric"]=="REL-016"})==14,"acceptance")
    require(sum(m["outcome"]=="success" for m in plan["main"]+plan["second"])==13,"outcomes")
