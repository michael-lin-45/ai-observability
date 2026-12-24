"""Offline-only G3 lifecycle regression. No service, socket, database or browser."""
import json
import sys
from pathlib import Path
from unittest.mock import patch
from test_m14_g3_edge import Box, PORT, task, rt, save

io=task.io
ROOT=Path("D:/m14obs/m14-r3-05-20261225-cg35")


def command(root):
    out=root/"A"/"driver"
    box=Box(None,"decode")
    now=task.d.now()
    argv=["--root-dir",str(root),"--out-dir",str(out),"--group","json-negative",
          "--port-base",str(PORT),"--base-ms",str(now-now%300000+30000),
          "--release-id",task.lock.RELEASE,"--mode","offline","--first","collector"]
    with box.install():
        code=task.main(argv,offline=box)
    doc=json.loads((out/"g3_summary.json").read_bytes())
    save(root/"A"/"command.json",dict(argv=argv,code=code,opens=box.opens,stopped=box.stopped))
    assert code==doc["exitCode"]==doc["i006Exit"]==0 and box.revoke and box.opens==box.stopped
    assert doc["businessStable"] and doc["beforeRevoke"]["rows"][0]=="M|0|1|3|2|3"
    assert doc["beforeReconciled"]==doc["reconciled"]
    assert doc["cold"]["rows"][0]=="M|0|1|0|0|0" and len(doc["validatedProfiles"])==2
    assert (out/"g3.exit").read_text()==(out/"i006.exit").read_text()=="0"


def lifecycle(out,case):
    out.mkdir()
    report=dict(cleanupErrors=[],exitCode=0,i006Exit=int(case=="joint"))
    a=io.Adapter(out,dict(group="json-negative",roles=[]),PORT,report)
    a.db_dir=out/"db-g2"
    a.db_dir.mkdir()
    db=a.db_dir/"data/observability.mv.db"
    a.owned_users=["fixture"]
    calls=[]
    if case=="old":
        (out/"i006.exit").write_text("0")
    if case=="double":
        task.fail(report,RuntimeError("original"))
    def sql(release,path,statements):
        assert path==a.db_dir and "checkpoint sync;" in statements
        calls.append("sql")
        if case=="double":
            raise PermissionError()
        return "0|\n0|\n0|"
    def read(path,online):
        assert path==db and online
        before=not calls
        calls.append("read")
        if before and case=="pre-error":
            raise OSError()
        auth="3|2|3" if before or case in ("old","double") else "0|0|0"
        if before and case=="appears":
            return ["M|0|0|"+auth]
        return ["M|0|1|"+auth,"F|changed" if before and case=="replace" else "F|original"]
    with patch.object(rt,"run_sql",sql),patch.object(rt,"wait_port_closed",lambda p:True), \
            patch.object(io,"cold_lines",read),patch.object(Path,"rglob",lambda p,s:iter([db])), \
            patch.object(rt,"sha256_file",lambda p:"offline-stub"):
        def verify(snapshot):
            assert calls==["read"] and snapshot["rows"][0].endswith("|3|2|3")
            if case=="pre-mismatch":
                raise ValueError("hot/cold mismatch")
        a.finish(verify)
    stages=[x["stage"] for x in report["cleanupErrors"]]
    assert stages=={"old":["revoke","cold"],"double":["revoke","cold"],"pre-error":["pre-cold"],
                   "pre-mismatch":["pre-reconcile"],"appears":["cold-business-drift"],
                   "replace":["cold-business-drift"]}.get(case,[])
    assert calls==(["read","read"] if case=="old" else ["read","sql","read"])
    if case=="old":
        assert report["cleanupErrors"][0]["type"]=="PermissionError"
    if case=="double":
        assert report["failure"]["kind"]=="RuntimeError" and report["exitCode"]==1
    if stages:
        report.update(exitCode=1,quarantined=True)
    task.seal_result(out,report)
    assert int((out/"i006.exit").read_text())==int(case=="joint")
    assert int((out/"g3.exit").read_text())==int(bool(stages))
    if case=="old":
        assert report["cleanupErrors"][-1]["stage"]=="joint-exit"
    try:
        rt.assert_mutable_path(a.db_dir,allowed_root=out)
    except PermissionError:
        return dict(case=case,calls=calls,stages=stages,sealed=True)
    raise AssertionError("sealed directory became mutable")


def profile(out,case):
    a=io.Adapter(out,dict(group="json-negative",roles=[]),PORT,{})
    a.prom_port=PORT+4
    url="observability.metrics.prometheus.base-url"
    source="observability.metrics.query-source"
    env=a.init_profile()
    if case=="missing":
        del env[url]
    env.update({"foreign":{url:"http://192.0.2.1:20704"},"default":{url:"http://127.0.0.1:19864"},
                "wrong-port":{url:"http://127.0.0.1:20705"},"wrong-source":{source:"prometheus"},
                "redis-default":{"OBS_REDIS_PORT":"6379"},"redis-host":{"spring.data.redis.host":"192.0.2.1"},
                "redis-url":{"SPRING_DATA_REDIS_URL":"redis://localhost"},
                "redis-alias":{"SPRING_DATA_REDIS_PORT":"6379"},
                "alias":{"OBSERVABILITY_METRICS_QUERY_SOURCE":"prometheus"},
                "indirect":{"SPRING_APPLICATION_JSON":"{}"},"legacy":{"OBS_PROMETHEUS_URL":"x"}}.get(case,{}))
    class Boundary(Exception):
        pass
    with patch.object(rt.sp,"Popen",side_effect=Boundary) as proc:
        try:
            with rt.run_backend(task.RELEASE,out,out/"db-g2",case,PORT,PORT+1,PORT+2,PORT+4,
                                env,tracked_manifest=task.MANIFEST,isolated=True,validate_env=a.validate_env):
                raise AssertionError("process started")
        except Boundary:
            assert case=="valid" and proc.call_count==1
        except task.chk.SourceMismatchError:
            assert case!="valid" and not proc.called
    return dict(case=case,processBoundary=proc.call_count)


if __name__=="__main__":
    assert __debug__ and len(sys.argv)==2
    if sys.argv[1]=="driver":
        command(ROOT)
    else:
        assert sys.argv[1].startswith("checks") and sys.argv[1].isalnum()
        out=ROOT/"offline"/sys.argv[1]
        rt.assert_mutable_path(out,allowed_root=ROOT)
        out.mkdir()
        rows=[lifecycle(out/k,k) for k in ("normal","joint","old","double","appears","replace","pre-error","pre-mismatch")]
        env=[profile(out/"profiles",k) for k in ("valid","foreign","default","wrong-port","wrong-source",
                                               "alias","indirect","legacy","missing","redis-host","redis-default",
                                               "redis-url","redis-alias")]
        save(out/"results.json",dict(lifecycle=rows,profiles=env))
        print(len(rows),len(env))
