"""G1 input deltas only. Historical measurements never become new service observations."""
import datetime as dt
import hashlib
import json
from pathlib import Path

import m13_checkers as chk
import m13_runtime as rt
import m14_g2_contract as lock
from m14_g2_contract import require
import run_c_g1_fixed_pages as base
import run_m13_b3 as b3

D = Path("D:/m14obs/m14-r3-02-20261224-161224-7e14d9/D")
BANK = base.BANK_CSV.parent
BANK_LOCKS = {
    "A": ("f9e954b9d786d18183ea67e747f4ae1f23993825402a7b42b629d6c3febff73c",
          "5d2fe8d6033fac9ed26e093db1eab5026aedda0465e6bdab70f0cde8c78279bd"),
    "B": ("e41d783dd1a1d73f66a34f3fad4a7e415f277936e1b0f8182278a6c8ca77bb07",
          "e18ec086adce058eda38fde76e53e0378250af9b20449b5c910d091acb14b4ea")}
IDS = ("RUN-011", "RUN-012", "RUN-014", "RUN-024", "REL-016", "REL-001")


def locked(path, expected):
    require(rt.sha256_file(path) == expected, "source drift " + path.name)
    return {"path": path.as_posix(), "sha256": expected}


def bank_times(side, rows, sources):
    files = sorted((BANK/side).glob("*-metrics.json"))
    refs = [(p,rt.sha256_file(p)) for p in files]
    signature = hashlib.sha256("".join(p.name+":"+h+"\n" for p,h in refs).encode()).hexdigest()
    require(signature=={"A":"184b520e05c7652f49679a9dd8e7d843df1c501ed076e7345edd8c5041e771f7",
                        "B":"944ce43cc5a1b32b2bafb4335fc132db38c1a7af221c6144862d9db2d3be6dd3"}[side],
            "historical OTLP inputs")
    times = {}
    for path, digest in refs:
        sources.append(locked(path,digest))
        for resource in json.loads(path.read_bytes())["data"].get("resourceMetrics",[]):
            for scope in resource.get("scopeMetrics",[]):
                for metric in scope.get("metrics",[]):
                    if metric["name"] not in ("gen_ai.client.token.usage","ai.agent.http.request.count"):
                        continue
                    for point in metric["sum"]["dataPoints"]:
                        mid = "REL-016"
                        if metric["name"]=="gen_ai.client.token.usage":
                            direction, = [a["value"]["stringValue"] for a in point["attributes"]
                                          if a["key"]=="gen_ai.token.type"]
                            mid = {"input":"RUN-011","output":"RUN-012"}[direction]
                        ns = int(point["timeUnixNano"])
                        instant = dt.datetime.fromtimestamp(ns//10**9,dt.timezone.utc)
                        local = instant.replace(tzinfo=None)+dt.timedelta(hours=9,microseconds=(ns%10**9+500)//1000)
                        value = float(point.get("asInt",point.get("asDouble")))
                        row, = [r for r in rows if r["metric_id"]==mid and float(r["metric_value"])==value
                                and dt.datetime.fromisoformat(r["window_end"])==local]
                        key = row["fingerprint"]
                        require(key not in times, "duplicate OTLP pair")
                        times[key] = dict(input=path.name, endNs=ns, csv=row["window_end"],
                            grid=b3.iso_z(dt.datetime.fromtimestamp(((ns-1)//300000000000+1)*300,dt.timezone.utc)))
    require(set(times)=={r["fingerprint"] for r in rows}, "unpaired OTLP/CSV")
    return times


def bank():
    sources = [locked(base.BANK_CSV, "c57b774743e20ea356acf272d8f5011071ea21c0a181934cb2a78108c67b5e5b"),
               locked(lock.FULL, lock.FULL_SHA),
               locked(BANK/"range.json","3b4697caf387b14056e319f2d509a4e8fdbb96be1616668d4ceaae10611341b4")]
    pages = {}
    for side, (hits, directions, counts) in {
        "A": ([9810.186933333334], [8777, 1283, 4], [5, 5, 6]),
        "B": ([11579.3079, 10338.5386], [8990, 957, 4], [6, 6, 3]),
    }.items():
        group = "bank" + side
        w = base.hist_window(group)
        system = w["systemKey"]
        maps = {}
        for kind, digest in zip(("hot", "cold"), BANK_LOCKS[side]):
            path = BANK/side/(kind+"-query.json")
            sources.append(locked(path, digest))
            code, body = json.loads(path.read_bytes())
            require(code == 200 and body["code"] == 0 and body["meta"]["applied_systems"] == [system],
                    "bank envelope/scope")
            data = body["data"]
            keyed = {}
            for mid in ("RUN-011", "RUN-012", "RUN-014", "REL-016"):
                r = data[mid]
                require(r["window"] == "5m" and r["metricId"] == mid and
                        r["source"].startswith("prometheus" if kind == "hot" else "sql"), "bank source")
                keyed[mid] = {p["timestamp"]: p["value"] for p in r["points"]}
                require(len(keyed[mid]) == len(r["points"]) and all(
                    p.get("systemKey") in (None, system) for p in r["points"]), "bank point binding")
            maps[kind] = keyed
        hot, cold = maps["hot"], maps["cold"]
        require(list(hot["RUN-014"].values()) == hits, "hot grid sequence")
        grid = []
        for stamp, value in hot["RUN-014"].items():
            require(abs(hot["RUN-011"][stamp]+hot["RUN-012"][stamp]-value)<1e-8, "hot operands")
            actual = cold["RUN-014"].get(stamp)
            if actual is not None:
                require(actual == sum(directions[:2]) and
                        [cold[k][stamp] for k in ("RUN-011", "RUN-012", "REL-016")] == directions, "cold operands")
            grid.append(dict(end=stamp, hot=value, cold=actual, hotMinusCold=None if actual is None else value-actual,
                             paired=actual is not None))
        manifest, = [m for m in json.loads(lock.FULL.read_bytes()) if m["system"] == system and m["from"] == w["from"]]
        rows = base.load_hist_rows(group)
        raw = bank_times(side, rows, sources)
        require({r["grid"] for r in raw.values()}=={grid[0]["end"]}, "first grid correspondence")
        proofs = {r["fingerprint"]: r for r in manifest["proofs"]}
        require({r["fingerprint"] for r in rows} == set(proofs) and len(rows) == len(proofs), "fact keys")
        deltas = []
        for mid, count, expected in zip(("RUN-011", "RUN-012", "REL-016"), counts, directions):
            parts = sorted([r for r in rows if r["metric_id"] == mid], key=lambda r:r["window_end"])
            total = 0
            previous = {}
            for r in parts:
                value = float(r["metric_value"])
                series = r["source_series_key"], r["tags_json"]
                if r["temporality"] == "CUMULATIVE":
                    require(series in previous or proofs[r["fingerprint"]]["zeroOrigin"], "unproven cumulative start")
                    change = value-previous.get(series, 0)
                    previous[series] = value
                else:
                    require(r["temporality"] == "DELTA", "counter type")
                    change = value
                require(change >= 0, "counter reset")
                total += change
                deltas.append(dict(key=r["fingerprint"], metric=mid, end=r["window_end"], delta=change))
            require(total == expected and len(parts) == count, "fact count or contribution")
        pages[side] = dict(historical=maps, grid=grid, frozenWindow=w, factContributions=deltas, rawTimes=raw,
                           csvOffsetHoursAgainstRaw=9, frozenReplayOffsetHours=8,
                           sameUtcGrid=all(item["end"] == w["to"] for item in grid))
    return dict(cases=["PLT-TC-003", "PLT-TC-004"], sources=sources, bank=pages, live="NOT_RUN",
                gap="Historical query at 15:05/15:10Z vs r2 fixed 16:05Z. No 15:10 cold point. No inferred zero.")


def df_facts(src, refs):
    snapshots = []
    for name,sha in (("cold","0a140f90b7c75b6c09bbdaa749b8d30749eddb008967e306dd8d1a34884021a8"),
                     ("finish","a2971bc6e8aa144e8c7b0e6e545c7cd95188d867224ecb6d561a86bcfaa082fc")):
        refs.append(locked(base.DF_DIR/(name+"-metric_fact.csv"),sha))
        rows = base.load_hist_rows("main" if name=="cold" else "full")
        snapshot = {r["fingerprint"]:(r["metric_id"],r["window_end"],float(r["metric_value"])) for r in rows}
        require(len(snapshot)==len(rows) and all(r["temporality"]=="DELTA" for r in rows),"DF facts")
        snapshots.append(snapshot)
    first, last = snapshots
    require(first.items()<=last.items() and len(first)==33 and len(last)==49, "DF replacement or loss")
    requests = sorted(t for m,t,v in first.values() if m=="REL-016" and v==1)
    require(len(requests)==14 and requests[7]<"2026-12-23 03:35:00"<requests[8], "DF request windows")
    paired = {}
    for role, keys in (("main",set(first)),("naming",last.keys()-first.keys())):
        by_at = {}
        for key in keys:
            mid,t,v = last[key]
            if mid!="REL-016" and v:
                require(mid not in by_at.setdefault(t,{}),"duplicate direction")
                by_at[t][mid] = dict(key=key,value=v)
        for turn,(stamp, pair) in zip(src["turns"],sorted(by_at.items()),strict=True):
            require([pair[k]["value"] for k in IDS[:2]] == [turn[role+"Input"],turn[role+"Output"]],
                    "DF snapshot per-call directions")
            paired[turn[role+"Receipt"]] = dict(at=stamp, facts=pair)
    return dict(pairs=paired, requests=requests, mainCount=len(first), fullCount=len(last),
                matchBy="direction pair and chronological position, no r2 event identity")


def df_inputs():
    idx, ledger = D/"D-input-index.json", D/"D-source-ledger.json"
    refs = [locked(idx, "a3b2d9c7347a7cf9cdac605ffe84b2090969b97f43dc2737590c50a3a7565689"),
            locked(ledger, "775703a2ccc712fe2c6e9dd06afb9f1a37dbc4851bf2ebe50c8af9c8b02d3b57")]
    df = json.loads(idx.read_bytes())["historicalDF"]
    require(df["version"] == "09a69a51d2f7ed251de8e12c8bd30c58e020c84c", "DF revision")
    src, = [r for r in df["sources"] if Path(r["path"]) == base.DF_MD]
    refs.append(locked(base.DF_MD, src["sha256"]))
    parsed = chk.parse_df_phase3_md(base.DF_MD)
    mixed = []
    for line in base.DF_MD.read_text(encoding="utf8").splitlines()[39:45]:
        name, ids, http, state, success, failure, usage = [s.strip() for s in line.strip("|").split("|")]
        mixed.append(dict(name=name, ids=ids, http=int(http), state=state, success=int(success),
                          failure=int(failure), usage=usage))
    return refs, parsed, mixed


def df_chain(src, mixed, *, combine=False):
    chk.check_df_cohort_integrity({"chat1To6SliceUsedAsMixed": any(
        str(r.get("turnId", "")).startswith("chat-") for r in mixed),
        "syntheticZeroRowsDividedAcrossCohorts": combine}, src)
    require([r["name"] for r in mixed] == [f"mixed {n}" for n in range(1,7)]
            and len({r["ids"] for r in mixed}) == 6, "mixed membership")
    for i, item in enumerate(mixed):
        expected = ("error / failed", 0, 1, "代码失败，无 LLM") if i == 4 else ("normal / succeeded", 1, 0, "0 / 0")
        require(item["http"] == 200 and tuple(item[k] for k in ("state","success","failure","usage")) == expected,
                "mixed outcome or usage")
    turns = src["turns"]
    _, original, separate = df_inputs()
    chk.check_df_turns(original, turns)
    require(src == original and mixed == separate, "changed source directions or mixed identity")
    require([t["turnId"] for t in turns] == [f"chat-{n}" for n in range(1,9)], "chat membership")
    book = {}
    versions = []
    for kind in ("main", "naming"):
        for t in turns if kind == "main" else reversed(turns):
            key = t[kind+"Receipt"]
            require(key and key not in book, "duplicate call identity")
            book[key] = dict(turn=t["turnId"], role=kind, input=t[kind+"Input"], output=t[kind+"Output"])
            total = sum(x["input"] + x["output"] for x in book.values())
            versions.append(dict(call=key, ordinal=len(book), total=total, effectiveTurns=len({x["turn"] for x in book.values()})))
    require(versions[7]["total"] == 3846 and versions[-1]["total"] == 9493, "DF total")
    require([sum(r["input"]+r["output"] for r in book.values() if r["turn"]==t["turnId"]) for t in turns]
            == [1292,975,1315,1216,1164,1284,1049,1198], "DF direction pair")
    titles = [t["namingReceipt"] for t in reversed(turns)]
    return dict(calls=book, expectedTransitions=versions, expectedReverseReplayKeys=titles,
        replayPassesRequired=2, mixed=mixed, expectedChain=project(book, titles, [titles,titles], titles[-1]),
        historicalMean=versions[-1]["total"]/8, combinedMean=None,
        gaps=["no r2 receipt identity or event times", "no independent common-cohort usage proof for mixed 6",
              "version invalidation and replay require live evidence"])


def project(book, titles, repeats, withdraw):
    """Source expectations only. Never assign server versions or assume a cache read."""
    require(len(book)==16 and titles==[k for k,r in book.items() if r["role"]=="naming"]
            and len(titles)==8 and repeats==[titles,titles] and withdraw in titles, "DF replay membership/order")
    keys = list(book)
    steps = []
    for action, group in (("main",keys[:8]), ("titles",titles), ("reverse1",repeats[0]),
                          ("reverse2",repeats[1]), ("withdraw",[withdraw])):
        if action=="main":
            effective = {}
        before = dict(effective)
        for key in group:
            if action=="withdraw":
                del effective[key]
            else:
                effective[key] = book[key]
        directions = [sum(v[k] for v in effective.values()) for k in ("input","output")]
        if action.startswith("reverse"):
            require(before==effective, "replay changed contributions")
        steps.append(dict(action=action, calls=group, active=list(effective), directions=directions,
            expectedFormal=None if action=="withdraw" else sum(directions),
            expectedStatus="WAITING_SOURCE" if action=="withdraw" else "FRESH",
            requiredEvidence=["per-key receipts","effective rows","revision before/after","hot/cold reads",
                              "prior-version cache hits=0","same-window views"], live="NOT_RUN"))
    require(steps[0]["directions"]==[3188,658] and steps[1]["directions"]==[5860,3633],
            "DF call version directions")
    return steps


HISTORY = Path("D:/m13obs/r2/run-r2-b3-live-2")
START, MID, END = (f"2026-12-23T00:{m:02d}:00Z" for m in (0, 5, 10))


def nine(turns, withdrawn=False):
    require(len(turns) == 9, "nine turns")
    for i, t in enumerate(turns):
        missing = withdrawn and i == 7
        expected = b3.turn("t"+str(i+1), MID, "2026-12-23T00:0"+("1" if i < 3 else "2")+":00Z",
            inp=[12,12,6,10,8,8,8,8,0][i], out=[3,3,2,2,2,2,2,2,0][i],
            terminal={7:"BUSINESS_FAILED", 8:"COMPLETED_ZERO_MODEL"}.get(i, "COMPLETED"),
            model_called=i != 8, receiptIn="WITHDRAWN" if missing else "VERIFIED",
            receiptOut="WITHDRAWN" if missing else "VERIFIED")
        require(t == expected, "original 3+6 cohort, business failure and zero-model identity")


def window(sk, start, end):
    return {"systemKey": sk, "from": start, "to": end, "step": "5m"}


def formula():
    refs = [locked(HISTORY/"b3-turn-ledger.json", "1a22ed27f8037b4936f41f24a2503a0f5c47bcc25fa80945771be5fbc812fea2"),
            locked(HISTORY/"b3-live.dom.json", "cac7fc7b9d279d647f189044c5e0432a8f40ac3e19308be699284d82be388167")]
    ledger, dom = [json.loads(Path(ref["path"]).read_bytes()) for ref in refs]
    require(len(ledger) == 15 and len(dom["results"]) == 30, "15-version inventory")
    datasets = []
    def add(name, turns, expected, minute=False, end=MID):
        sk = "b3-"+name
        d = b3.derive_batch_from_turns(sk, "v1", START, end, turns, minute_res=minute)
        if not d["rows"]:
            d["manifest"]["coverage"][0]["accepted"] = None
            d["statuses"] = dict.fromkeys(IDS, "NO_DATA")
        d.update(window=window(sk, START, end), expected=expected)
        datasets.append(d)
        return d

    missing = [None]*4
    for wd in (False, True):
        name = "nine-withdrawn" if wd else "nine"
        turns = ledger["b3-"+name]["turns"]
        nine(turns, wd)
        add(name, turns, (missing if wd else [72,18,90,10])+[9,.1], True)
    add("5m-only", ledger["b3-5m-only"]["turns"], missing+[9,None])
    add("empty-window", [], [None]*6, True)
    add("verified-zero", [ledger["b3-nine"]["turns"][8]], [0,0,0,0,1,None])
    left = ledger["b3-left-bound"]["turns"]
    bound = add("left-bound", left, missing+[9,.1], True)
    only = add("left-only", [], [None]*6, True)
    t0 = dt.datetime.fromisoformat(START)
    require([r["metric_value"] for r in bound["rows"]] == [2,4,3], "minute split")
    for sec, row, proof in zip((70,110,300), bound["rows"], bound["manifest"]["proofs"], strict=True):
        at = t0+dt.timedelta(seconds=sec)
        require(row["window_end"] == b3.h2_ts(at), "minute boundary")
        series = row["source_series_key"] = "minute-b" if sec==110 else "minute-a"
        proof["digest"] = b3.fact_digest(bound["sk"], row["metric_id"], row["fingerprint"],
            b3.iso_z(at-dt.timedelta(seconds=1)), b3.iso_z(at), row["metric_value"], row["tags_json"], series)
    bound["closedMinuteRequests"] = [0,6,0,0,3]
    for d in (bound, only):
        d["rows"].append(dict(bound["rows"][0], system_key=d["sk"], fingerprint=d["sk"]+"-excluded",
            metric_value=120., window_start=b3.h2_ts(t0-dt.timedelta(seconds=1)), window_end=b3.h2_ts(t0),
            observed_at=b3.h2_ts(t0)))
    for reverse in (False, True):
        d = add("weighted-reverse" if reverse else "weighted", ledger["b3-weighted"]["turns"],
                [67,33,100,25,4,None], end=END)
        if reverse:
            d["rows"].reverse()
        d["probes"] = [(window(d["sk"], START, MID), {"RUN-024":10}),
                       (window(d["sk"], MID, END), {"RUN-024":30})]
    add("input-only", ledger["b3-input-only"]["turns"], missing+[5,None], end=END)
    inventory = {}
    for sk in ledger:
        replay = any(d["sk"] == sk for d in datasets)
        views = [dict(locale=r["locale"], route=r["route"], reload=r.get("refreshedMatch"),
                      hasReloadRequest=bool(r.get("networkAfterReload"))) for r in dom["results"] if r["key"]==sk]
        require(len(views)==2, "historical view count")
        action = ("formula" if replay else "replace-by-source" if sk.startswith("b3-df-") else "reference-only")
        inventory[sk] = dict(historical=views, action=action, currentCandidateViews="NOT_RUN",
                             missing=["zh-CN initial/reload","en-US initial/reload"])
    return dict(sources=refs, versions=inventory, datasets=datasets, live="NOT_RUN",
                cases=["PLT-TC-005", "PLT-TC-009", "PLT-TC-010", "APP-TC-005"],
                excluded=["trend-only zero needs a paired trend source", "DF is independently locked"])


def plan(group):
    if group == "bank":
        return bank()
    if group == "formula":
        return formula()
    require(group == "df", "unexpected group")
    refs, src, mixed = df_inputs()
    return dict(cases=["PLT-TC-007","PLT-TC-008","APP-TC-040","APP-TC-047"], sources=refs,
                historicalFacts=df_facts(src,refs), live="NOT_RUN", **df_chain(src, mixed))
