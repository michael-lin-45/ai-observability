"""Run the actual bank launcher through target validation, without starting a model."""
import json
from pathlib import Path
import shutil
import subprocess
import tempfile

REPO = Path(__file__).resolve().parents[2]
ENTRY = "scripts/observability/run-jiuwen-java-carrier-bank.ps1"


def main():
    with tempfile.TemporaryDirectory() as temp:
        root = Path(temp)
        for name in (ENTRY, "scripts/observability/jiuwen-bank-artifacts.ps1",
                     "scripts/observability/IngestLaunchPreflight.ps1",
                     "observability/scripts/Resolve-IngestToken.ps1",
                     "observability/scripts/IngestLaunchPreflight.ps1"):
            (root / name).parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(REPO / name, root / name)
        owned = root / "tmp/test/owned"
        owned.mkdir(parents=True)
        state = owned / "state.json"
        ready = dict(phase="READY", backendPort=9090, collectorPort=19318)

        def check(label, expected, *args):
            result = subprocess.run(["pwsh.exe", "-File", ENTRY, "-Only", "balance-agent",
                                     "-PortOffset", "20000", *args], cwd=root, text=True,
                                    encoding="utf-8", capture_output=True, timeout=40)
            assert result.returncode == 2 and expected in result.stdout, (label, result.stdout, result.stderr)
            print("PASS", label)

        check("shared requires shared state", "共用观测栈状态文件不存在")
        opts = ["-CredentialMode", "Owned", "-OwnedRunRoot", owned]
        check("missing owned state", "必须提供 -ObservabilityStatePath", *opts)
        check("outside root", "inside OwnedRunRoot", *opts, "-ObservabilityStatePath", root / "other.json")
        opts.extend(["-ObservabilityStatePath", state])
        for field, value, reason in (("phase", "STARTING", "phase-not-ready"),
                                     ("backendPort", 1, "backendPort-mismatch"),
                                     ("collectorPort", 1, "collectorPort-mismatch")):
            state.write_text(json.dumps({**ready, field: value}), encoding="utf-8")
            check(field, reason, *opts)
        state.write_text(json.dumps(ready), encoding="utf-8")
        # Deliberately omit the jar. Reaching the artifact check proves the real admission
        # path consumed only this READY file, without relying on shared state.
        check("owned reaches artifact admission", "缺 jar", *opts)


if __name__ == "__main__":
    main()
