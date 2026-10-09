"""The live runner must refuse a stale nested extension before starting Java."""
import subprocess
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SCRIPT = ROOT / "scripts/observability/check-jiuwen-java-artifact.ps1"


def invoke(demo, extension, app=None, spec=None, adapters=None):
    arguments = ["pwsh", "-NoProfile", "-File", str(SCRIPT),
                 "-DemoJar", str(demo), "-ExtensionJar", str(extension)]
    if app is not None:
        arguments.extend(["-AppJar", str(app)])
    if spec is not None:
        arguments.extend(["-SpecJar", str(spec)])
    if adapters is not None:
        arguments.extend(["-AgentCoreAdaptersJar", str(adapters)])
    return subprocess.run(arguments,
                          capture_output=True, text=True, encoding="utf-8")


def jars(tmp_path, embedded=b"fresh-extension"):
    extension = tmp_path / "agent-service-adapters-agentcore-ext-0.1.2.jar"
    extension.write_bytes(b"fresh-extension")
    demo = tmp_path / "demo.jar"
    with zipfile.ZipFile(demo, "w") as archive:
        archive.writestr("BOOT-INF/lib/agent-service-adapters-agentcore-ext-0.1.2.jar", embedded)
    return demo, extension


def test_matching_nested_artifact_emits_provenance(tmp_path):
    result = invoke(*jars(tmp_path))
    assert result.returncode == 0, result.stderr
    assert "extensionSha256" in result.stdout


def test_stale_nested_artifact_is_refused(tmp_path):
    result = invoke(*jars(tmp_path, b"old-extension"))
    assert result.returncode != 0
    assert "STALE_EXTENSION" in result.stderr


def test_missing_nested_extension_is_refused(tmp_path):
    demo, extension = jars(tmp_path)
    with zipfile.ZipFile(demo, "w") as archive:
        archive.writestr("BOOT-INF/lib/other.jar", b"x")
    result = invoke(demo, extension)
    assert result.returncode != 0
    assert "MISSING_EXTENSION" in result.stderr


def app_jars(tmp_path, embedded=b"fresh-app", present=True):
    demo, extension = jars(tmp_path)
    app = tmp_path / "agent-service-app-0.1.3.jar"
    app.write_bytes(b"fresh-app")
    if present:
        with zipfile.ZipFile(demo, "a") as archive:
            archive.writestr("BOOT-INF/lib/agent-service-app-0.1.3.jar", embedded)
    return demo, extension, app


def test_matching_app_and_extension_emit_both_provenance_hashes(tmp_path):
    result = invoke(*app_jars(tmp_path))
    assert result.returncode == 0, result.stderr
    assert "appSha256" in result.stdout
    assert "extensionSha256" in result.stdout


def test_stale_app_cannot_pass_even_when_extension_matches(tmp_path):
    result = invoke(*app_jars(tmp_path, embedded=b"old-app"))
    assert result.returncode != 0
    assert "STALE_APP" in result.stderr


def test_missing_app_is_refused_when_live_runner_requests_app_guard(tmp_path):
    result = invoke(*app_jars(tmp_path, present=False))
    assert result.returncode != 0
    assert "MISSING_APP" in result.stderr


def spec_jars(tmp_path, embedded=b"fresh-spec", present=True):
    demo, extension, app = app_jars(tmp_path)
    spec = tmp_path / "agent-service-spec-0.1.3.jar"
    spec.write_bytes(b"fresh-spec")
    if present:
        with zipfile.ZipFile(demo, "a") as archive:
            archive.writestr("BOOT-INF/lib/agent-service-spec-0.1.3.jar", embedded)
    return demo, extension, app, spec


def test_matching_spec_protects_new_carrier_abi(tmp_path):
    result = invoke(*spec_jars(tmp_path))
    assert result.returncode == 0, result.stderr
    assert "specSha256" in result.stdout


def test_stale_spec_is_rejected_even_when_app_and_extension_match(tmp_path):
    result = invoke(*spec_jars(tmp_path, embedded=b"old-spec"))
    assert result.returncode != 0
    assert "STALE_SPEC" in result.stderr


def test_missing_spec_is_rejected_when_requested(tmp_path):
    result = invoke(*spec_jars(tmp_path, present=False))
    assert result.returncode != 0
    assert "MISSING_SPEC" in result.stderr


def test_spec_ext_is_not_counted_as_the_base_spec(tmp_path):
    artifacts = spec_jars(tmp_path)
    with zipfile.ZipFile(artifacts[0], "a") as archive:
        archive.writestr("BOOT-INF/lib/agent-service-spec-ext-0.1.2.jar", b"different-spec-extension")
    result = invoke(*artifacts)
    assert result.returncode == 0, result.stderr
    assert "specSha256" in result.stdout


def adapter_jars(tmp_path, embedded=b"fresh-adapters", present=True):
    demo, extension, app, spec = spec_jars(tmp_path)
    adapters = tmp_path / "agent-service-adapters-agentcore-0.1.3.jar"
    adapters.write_bytes(b"fresh-adapters")
    if present:
        with zipfile.ZipFile(demo, "a") as archive:
            archive.writestr("BOOT-INF/lib/agent-service-adapters-agentcore-0.1.3.jar", embedded)
    return demo, extension, app, spec, adapters


def test_matching_base_adapters_protects_registrar_hooks(tmp_path):
    result = invoke(*adapter_jars(tmp_path))
    assert result.returncode == 0, result.stderr
    assert "agentCoreAdaptersSha256" in result.stdout


def test_stale_base_adapters_is_rejected(tmp_path):
    result = invoke(*adapter_jars(tmp_path, embedded=b"old-adapters"))
    assert result.returncode != 0
    assert "STALE_AGENTCORE_ADAPTERS" in result.stderr


def test_extension_entry_cannot_substitute_missing_base_adapters(tmp_path):
    result = invoke(*adapter_jars(tmp_path, present=False))
    assert result.returncode != 0
    assert "MISSING_AGENTCORE_ADAPTERS" in result.stderr
