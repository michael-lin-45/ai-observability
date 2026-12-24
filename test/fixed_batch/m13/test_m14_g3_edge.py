"""Offline I/O only. Run the actual G3 command parser and Collector adapter."""
import argparse
import json
import re
from pathlib import Path

import test_m14_g3 as old
from test_m14_g3 import src,task,rt,save,PORT,BASE


class Box(old.Sandbox):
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
          "--base-ms",str(BASE),"--release-id",task.lock.RELEASE,"--mode","offline","--first","collector"]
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
    ok=fault in ("good","decode")
    assert int(not ok)==status==doc["exitCode"]==int((dest/"g3.exit").read_text())
    assert result["post"] and not result["cleanup"] and box.revoke and box.opens==box.stopped
    if ok:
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
    ap.add_argument("--faults",nargs="+",choices=["good","decode","decode-leak","decode-http","decode-length",
        "decode-trend","lost-correction","unsafe-log","no-brother","wrong-key","lost-refusal","legacy",
        "wrong-sum","forbidden","witness","rule-leak"],default=["good","decode"])
    args=ap.parse_args()
    assert __debug__ and args.out.resolve().parent==Path("D:/m14obs/m14-r3-05-20261224-cg32-pre")
    assert re.fullmatch("a6[a-z0-9]+",args.out.name)
    args.out.mkdir(exist_ok=False)
    with src.Codec(args.out) as codec:
        records=[run(args.out,codec,g,fault) for g in args.cases for fault in args.faults]
    save(args.out/"results.json",records)
