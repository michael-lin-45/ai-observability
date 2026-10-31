"""Fresh child JVMs exercise actual S role factories; requires a matching clean bank test summary.

Usage: python test/observability/jiuwen_native_meter_roles.py --bank-summary <summary.json> --output <new-directory>
Only compiles an owned Java source fixture; never installs dependencies or edits a source tree.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

sys.stdout.reconfigure(encoding="utf-8", errors="replace")
ROOT = Path(__file__).resolve().parents[2]
BANK = Path("D:/GitHub/closures/r37-sp-solution-1030/common/example/bank-intent-acceptance-demo")
JAVA = Path("C:/Program Files/Java/jdk-17/bin")

def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()

def sources():
    return {str(p.relative_to(BANK)): sha(p) for p in sorted(BANK.rglob("*")) if p.is_file()
            and "target" not in p.relative_to(BANK).parts and (p.name == "pom.xml" or "src" in p.relative_to(BANK).parts)}

def files(base):
    return {str(p.relative_to(base)): sha(p) for p in sorted(base.rglob("*")) if p.is_file()}

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--bank-summary", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    out = args.output.resolve()
    out.mkdir(parents=True, exist_ok=False)
    repository = Path(os.environ["R37_TEST_REPOSITORY"])
    baseline = json.loads(args.bank_summary.read_text(encoding="utf-8"))
    before, dependencies = sources(), files(repository)
    if baseline.get("exit") != 0 or not baseline.get("sourceStable") or not baseline.get("dependencyStable"):
        raise RuntimeError("fresh successful bank clean test prerequisite missing")
    if "clean" not in baseline["command"] or "test" not in baseline["command"] or baseline["sourceAfter"] != before:
        raise RuntimeError("bank clean test is not bound to current source/POM")
    if baseline["dependencyAfter"] != dependencies:
        raise RuntimeError("bank clean test dependency snapshot mismatch")
    transfer = BANK / "transfer-agent-runtime/target/surefire-reports"
    report = next(transfer.glob("TEST-*NativeMeterTransferCompositionTest.xml"))
    properties = {p.get("name"): p.get("value") for p in ET.parse(report).getroot().findall("properties/property")}
    cp = properties.get("surefire.test.class.path", properties["java.class.path"])
    modules = ["bank-demo-common", "balance-agent-runtime", "transfer-agent-runtime", "wealth-advisor-agent-runtime",
               "wealth-purchase-agent-runtime", "intent-agent-runtime", "general-assistant-agent-runtime"]
    class_before = {module: files(BANK/module/"target/classes") for module in modules}
    if any(not value for value in class_before.values()):
        raise RuntimeError("fresh bank module classes missing")
    cp = os.pathsep.join([str(BANK/module/"target/classes") for module in modules] + [cp])
    fixture = ROOT / "test/observability/fixtures/jiuwen_native_meter_roles.java"
    fixture_before = sha(fixture)
    (out/"fixture.java").write_bytes(fixture.read_bytes())
    classes = out/"fixture-classes"
    classes.mkdir()
    command = [str(JAVA/"javac.exe"), "-encoding", "UTF-8", "-cp", cp, "-d", str(classes), str(fixture)]
    compiled = subprocess.run(command, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    (out/"javac.log").write_bytes(compiled.stdout)
    children = []
    if compiled.returncode == 0:
        for role in ["balance", "purchase", "advisor", "intent"]:
            for business, native in [(False, True), (True, False), (True, True)]:
                key = f"{role}-business-{str(business).lower()}-native-{str(native).lower()}"
                argfile = out/(key+".args")
                argfile.write_text('-cp\n"'+os.pathsep.join([str(classes),cp]).replace('\\','/')+'"\nJiuwenNativeMeterRoles\n'
                                   +role+'\n'+str(business).lower()+'\n'+str(native).lower()+'\n', encoding="utf-8")
                command = [str(JAVA/"java.exe"), "@"+str(argfile)]
                start = time.time()
                with (out/(key+".log")).open("wb") as log:
                    child = subprocess.Popen(command, stdout=log, stderr=subprocess.STDOUT)
                    timed_out = False
                    try:
                        actual_exit = child.wait(timeout=60)
                    except subprocess.TimeoutExpired:
                        timed_out = True
                        child.kill()
                        actual_exit = child.wait(timeout=10)
                text = (out/(key+".log")).read_text(encoding="utf-8", errors="replace")
                phases = [line for line in text.splitlines() if line.startswith("M3_ROLE_")]
                record = dict(role=role, business=business, native=native, pid=child.pid, actualExit=actual_exit,
                              timedOut=timed_out, seconds=time.time()-start, command=command, phases=phases,
                              resultPresent=any(line.startswith("M3_ROLE_RESULT ") for line in phases))
                children.append(record)
                print(json.dumps(record, ensure_ascii=False))
    result = dict(javacExit=compiled.returncode, fixtureSha=fixture_before, fixtureAfterSha=sha(fixture), bankSummary=str(args.bank_summary.resolve()),
                  bankSummarySha=sha(args.bank_summary), children=children,
                  sourceBefore=before, sourceAfter=sources(), dependencyBefore=dependencies, dependencyAfter=files(repository),
                  classesBefore=class_before, classesAfter={module: files(BANK/module/"target/classes") for module in modules})
    result.update(fixtureStable=result["fixtureSha"]==result["fixtureAfterSha"], sourceStable=result["sourceBefore"]==result["sourceAfter"],
                  dependencyStable=result["dependencyBefore"]==result["dependencyAfter"],
                  classesStable=result["classesBefore"]==result["classesAfter"])
    passed = compiled.returncode == 0 and len(children)==12 and all(c["actualExit"]==0 and not c["timedOut"] and c["resultPresent"] for c in children)
    result["gateExit"] = 0 if passed and result["fixtureStable"] and result["sourceStable"] and result["dependencyStable"] and result["classesStable"] else 1
    (out/"summary.json").write_text(json.dumps(result, indent=2, ensure_ascii=False), encoding="utf-8")
    print(json.dumps({k:result[k] for k in ["javacExit","sourceStable","dependencyStable","classesStable","gateExit"]}))
    return result["gateExit"]

if __name__ == "__main__":
    sys.exit(main())
