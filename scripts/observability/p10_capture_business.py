"""Capture P10 business responses from the two live, owned backends of a ready window."""

import argparse
import hashlib
import json
import os
import re
import subprocess
import sys
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

from p10_verify_capture import check_body, checks, endpoint, v1_text_length, verify


BACKENDS = {"legacy": "legacy-backend", "jiuwen": "jiuwen-workflow"}
FIXTURE = Path(__file__).resolve().parents[2] / "test/observability/fixtures/jiuwen_dual_stack_fixture.json"
MESSAGES = {
    "legacy-chat-balance": "查询我的账户余额",
    "legacy-chat-wealth-turn1": "推荐几款稳健理财产品",
    "legacy-chat-wealth-turn2": "稳健",
    "legacy-chat-wealth-turn3": "中期",
    "jiuwen-chat-balance": "查询我的账户余额",
    "jiuwen-chat-wealth": "推荐几款稳健理财产品",
}


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def read_json(path):
    return json.loads(path.read_bytes())


def sha256(raw):
    return hashlib.sha256(raw).hexdigest()


def canonical(value):
    return json.dumps(value, ensure_ascii=False, sort_keys=True, separators=(",", ":")).encode("utf-8")


def fixture_bindings(root, owners, datasets):
    fixture_bytes = FIXTURE.read_bytes()
    fixture = json.loads(fixture_bytes)
    source_sha = sha256(fixture_bytes)
    expected_records = canonical({key: fixture[key] for key in ("account", "risk", "products")})
    bindings = {}
    for stack, owner in owners.items():
        path = Path(datasets[stack])
        if not path.is_absolute() or not path.resolve().is_relative_to(root):
            raise ValueError(f"{stack} dataset is outside the private window")
        path = path.resolve(strict=True)
        witness = owner["envWitness"]["keys"]
        for key, expected in (("P10_FIXTURE_ENABLED", "true"),
                              ("P10_FIXTURE_DATASET", str(path)),
                              ("P10_FIXTURE_DATASET_PATH", str(path))):
            values = [row["value"] for row in witness if row["key"] == key]
            if values != [expected]:
                raise ValueError(f"{stack} startup witness mismatch: {key}")
        data_bytes = path.read_bytes()
        dataset = json.loads(data_bytes)
        dataset_id = {
            "schema": "p10-fixture-dataset-v1",
            "target": stack,
            "case": "FE-11",
            "fixtureId": fixture["fixtureId"],
            "fixtureVersion": fixture["version"],
            "fixtureFileSha256": source_sha,
            "fixtureBodyDigest": fixture["sha256"],
            "expectationSource": "fixture",
        }
        if any(dataset.get(key) != value for key, value in dataset_id.items()) \
                or canonical(dataset.get("records")) != expected_records:
            raise ValueError(f"{stack} dataset does not match the source fixture")
        payload = {key: value for key, value in dataset.items()
                   if key not in {"datasetSha256", "loadedAt", "destination"}}
        digest = sha256(canonical(payload))
        receipt_path = path.with_name("load-receipt.json")
        receipt_bytes = receipt_path.read_bytes()
        receipt = json.loads(receipt_bytes)
        if dataset.get("datasetSha256") != digest or any(
            receipt.get(key) != value for key, value in {
                "schema": "p10-load-receipt-v1", "target": stack, "fixtureFileSha256": source_sha,
                "fixtureBodyDigest": fixture["sha256"], "datasetSha256": digest,
            }.items()
        ):
            raise ValueError(f"{stack} dataset load receipt mismatch")
        bindings[stack] = {"path": str(path), "fileSha256": sha256(data_bytes), "datasetSha256": digest,
                           "receiptPath": str(receipt_path), "receiptSha256": sha256(receipt_bytes),
                           "stackDbLoaded": receipt.get("stackDbLoaded")}
    return {"scope": "startup injection and dataset bytes", "sourcePath": str(FIXTURE),
            "fixtureFileSha256": source_sha, "fixtureVersion": fixture["version"], "stacks": bindings}


def listener_snapshot(ports):
    command = r"""
$ErrorActionPreference = 'Stop'
$ports = [int[]]($env:P10_CAPTURE_PORTS.Split(','))
$rows = foreach ($line in (& netstat.exe -ano -p TCP)) {
    if ($line -notmatch '^\s*TCP\s+\S+:(\d+)\s+\S+\s+LISTENING\s+(\d+)\s*$') { continue }
    $port = [int]$Matches[1]
    if ($port -notin $ports) { continue }
    $processId = [int]$Matches[2]
    $proc = Get-CimInstance Win32_Process -Filter "ProcessId=$processId"
    [pscustomobject]@{
        port = $port
        pid = $processId
        createdAt = if ($proc.CreationDate) { ([datetime]$proc.CreationDate).ToUniversalTime().ToString('o') }
    }
}
ConvertTo-Json -InputObject @($rows | Sort-Object port,pid -Unique) -Compress
"""
    env = dict(os.environ, P10_CAPTURE_PORTS=",".join(map(str, ports)))
    return json.loads(subprocess.check_output(["pwsh", "-NoProfile", "-Command", command],
                                             env=env, encoding="utf-8", timeout=12))


def require_live_owners(owners):
    rows = listener_snapshot(owner["ports"][0] for owner in owners.values())
    for stack, owner in owners.items():
        port = owner["ports"][0]
        matching = [row for row in rows if row["port"] == port]
        if len(matching) != 1 or matching[0]["pid"] != owner["pid"] \
                or matching[0]["createdAt"] != owner["createdAt"]:
            raise ValueError(f"{stack} port {port} no longer belongs to the window owner")


def window_owners(root):
    meta = read_json(root / "run-meta.json")
    run_id = meta["runId"]
    if Path(meta["runRoot"]).resolve() != root or meta["result"] != "READY" or meta["fixtureEnabled"] is not True:
        raise ValueError("the ON window must be READY and its runRoot must match")
    if not re.fullmatch(r"[A-Za-z0-9_-]+", run_id):
        raise ValueError("invalid run ID")
    owners = {}
    owner_rows = read_json(root / "evidence" / "owners.json")
    for stack, name in BACKENDS.items():
        recorded = [row for row in owner_rows if row["name"] == name]
        ready = [row for row in meta["components"] if row["name"] == name and row["ready"] is True]
        if len(recorded) != 1 or len(ready) != 1:
            raise ValueError(f"missing or duplicate {stack} owner/readiness")
        owner = recorded[0]
        if owner["pid"] != ready[0]["pid"] or owner["ports"] != ready[0]["ports"] \
                or len(owner["ports"]) != 1 or not owner.get("createdAt"):
            raise ValueError(f"mismatched {stack} owner/readiness")
        owners[stack] = owner
    return run_id, owners, meta["datasets"]


def capture(root):
    root = root.resolve(strict=True)
    run_id, owners, datasets = window_owners(root)
    require_live_owners(owners)
    binding = fixture_bindings(root, owners, datasets)
    output = root / "evidence" / "business-capture"
    output.mkdir()
    write_json(output / "fixture-binding-before.json", binding)
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}), NoRedirect())
    entries = []
    wealth_valid = True
    for name, filename, session, expected in checks(run_id):
        stack = name.split("-", 1)[0]
        url = f"http://127.0.0.1:{owners[stack]['ports'][0]}{endpoint(name, expected)}"
        if session:
            url += "?" + urllib.parse.urlencode({"sessionId": session})
        request = urllib.request.Request(url)
        if name in MESSAGES:
            request = urllib.request.Request(url, json.dumps({"message": MESSAGES[name]}).encode(),
                                             {"Content-Type": "application/json"})
        raw, status = b"", 0
        result = {"name": name, "url": url, "file": str(output / filename)}
        wealth_turn = name.startswith("legacy-chat-wealth-turn")
        try:
            if wealth_turn and not wealth_valid:
                result["reason"] = "earlier wealth turn did not reach its expected phase"
            else:
                require_live_owners({stack: owners[stack]})
                with opener.open(request, timeout=60) as response:
                    status, raw = response.status, response.read()
        except urllib.error.HTTPError as error:
            status, raw = error.code, error.read()
        except (OSError, ValueError, subprocess.SubprocessError) as error:
            result["reason"] = type(error).__name__
        (output / filename).write_bytes(raw)
        try:
            size = v1_text_length(raw)
            ok = status == 200 and check_body(raw, filename, expected, session)
        except (ValueError, AttributeError, TypeError, KeyError):
            size, ok = 0, False
        if wealth_turn:
            wealth_valid = ok
        entries.append(dict(result, status=status, bytes=size, ok=ok))
    receipt = output / "pl-capture-receipt.json"
    verdict = "PASS" if all(entry["ok"] for entry in entries) else "FAIL"
    write_json(receipt, {"schema": "p10-pl-captures-v1", "runId": run_id, "captures": entries, "verdict": verdict})
    result = verify(receipt)
    try:
        if fixture_bindings(root, owners, datasets) != binding:
            raise ValueError("fixture bytes or load receipt changed during capture")
        require_live_owners(owners)
    except (OSError, ValueError, KeyError, TypeError, subprocess.SubprocessError) as error:
        result.update(verdict="FAIL", bindingVerdict="FAIL", bindingReason=str(error))
    else:
        result["bindingVerdict"] = "PASS"
    write_json(output / "phase-verification.json", result)
    print(f"{run_id}: {result['verdict']} — {output}")
    return int(result["verdict"] != "PASS")


def write_json(path, value):
    with path.open("x", encoding="utf-8") as out:
        json.dump(value, out, ensure_ascii=False, indent=2)
        out.write("\n")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--run-root", type=Path, required=True)
    parser.add_argument("--check-fixture-only", action="store_true",
                        help="inspect recorded dataset bindings without a live process or business request")
    args = parser.parse_args()
    try:
        if args.check_fixture_only:
            root = args.run_root.resolve(strict=True)
            _, owners, datasets = window_owners(root)
            print(json.dumps(fixture_bindings(root, owners, datasets), ensure_ascii=False, indent=2))
            return 0
        return capture(args.run_root)
    except (OSError, ValueError, KeyError, TypeError, subprocess.SubprocessError) as error:
        print(str(error), file=sys.stderr)
        return 2


if __name__ == "__main__":
    sys.exit(main())
