"""Non-destructive review probes: no model/API calls, live service changes or shared DB writes.

The default expected Ext policy is false to reproduce RV31's assembly finding.
After fixing assembly use --expect-ext-policy true; exit 0 with false is diagnostic,
not a feature acceptance. The classpath comes from an existing verified test XML.
"""
import argparse
from pathlib import Path
import subprocess
import xml.etree.ElementTree as ET
import json


def run(args):
    output = args.output.resolve()
    output.mkdir(parents=True, exist_ok=False)
    classes = output / "classes"
    classes.mkdir()
    properties = {p.attrib["name"]: p.attrib.get("value", "") for p in
                  ET.parse(args.classpath_xml).getroot().findall("./properties/property")}
    classpath = str(args.ext_root.resolve() / "target/classes") + ";" + properties["java.class.path"]
    fixtures = Path(__file__).parent / "fixtures/jiuwen_n9_review"
    sources = []
    for source in fixtures.glob("*.java"):
        dest = output / source.name
        dest.write_text(source.read_text(encoding="utf-8"), encoding="utf-8")
        sources.append(str(dest))
    source = args.ext_root / ("src/test/java/com/openjiuwen/service/adapters/agentcore/ext/"
                              "middleware/otel/OtelConfirmationResumeRealPathTest.java")
    text = source.read_text(encoding="utf-8")
    replacements = {
        "class OtelConfirmationResumeRealPathTest {": "public class RailOrderReviewProbe {",
        "agent.registerRail(new A2ADelegateRail(registry));": """agent.registerRail(new A2ADelegateRail(registry));
            agent.registerRail(new AgentRail() {
                @Override public int getPriority() { return 91; }
                @Override public void beforeToolCall(AgentCallbackContext ctx) {
                    assertThat(ctx.getExtra().get("_otel_tool_span"))
                        .as("A2A90 runs before OTel0 creates the span slot").isNull();
                }
            });""",
        "    private record ExecutionProbe(": """    public static void main(String[] args) throws Exception {
        var probe = new RailOrderReviewProbe();
        probe.remoteFailureAppliedAfterAnActualInterruptHasItsOwnErrorToolSpan(false);
        System.out.println("ORIGINAL_RESUME_QUERY_ORDINAL_EVIDENCE_PARENT_ERROR=PASS");
        probe.remoteFailureAppliedAfterAnActualInterruptHasItsOwnErrorToolSpan(true);
        System.out.println("ORIGINAL_RESUME_STREAM_ORDINAL_EVIDENCE_PARENT_ERROR=PASS");
    }
    private record ExecutionProbe(""",
    }
    for old, new in replacements.items():
        if text.count(old) != 1:
            raise RuntimeError("Existing source changed; review the probe adaptation before running")
        text = text.replace(old, new)
    source = output / "RailOrderReviewProbe.java"
    source.write_text(text, encoding="utf-8")
    sources.append(str(source))
    java = args.java_home / "bin/java.exe"
    javac = args.java_home / "bin/javac.exe"
    with (output / "compile.log").open("w", encoding="utf-8") as log:
        result = subprocess.run([str(javac), "-encoding", "UTF-8", "-cp", classpath,
                                 "-d", str(classes), *sources], stdout=log, stderr=subprocess.STDOUT)
    if result.returncode:
        raise RuntimeError("Probe compilation failed; not a product RED")
    commands = {
        "profile": [str(java), "-cp", str(classes) + ";" + classpath,
                    "ProfileReviewProbe", args.expect_ext_policy],
        "original-rails": [str(java), "-cp", str(classes) + ";" + classpath,
                           "com.openjiuwen.service.adapters.agentcore.ext.middleware.otel.RailOrderReviewProbe"],
        "local-receipt": [str(java), "-cp", str(classes) + ";" + classpath,
                          "LocalReceiptReviewProbe", str(output / "owned-dbs")],
        "fatjar-sqlite": [str(java), "-Dloader.main=SqliteArtifactReviewProbe",
                          "-Dloader.path=" + str(classes), "-cp", str(args.fat_jar.resolve()),
                          "org.springframework.boot.loader.launch.PropertiesLauncher"],
    }
    summary = {"expect_ext_policy": args.expect_ext_policy, "feature_signoff": False, "probes": {}}
    for name, command in commands.items():
        with (output / (name + ".log")).open("w", encoding="utf-8") as log:
            result = subprocess.run(command, stdout=log, stderr=subprocess.STDOUT, timeout=90)
        summary["probes"][name] = {
            "exit": result.returncode,
            "controlled_output": [line for line in (output / (name + ".log")).read_text(
                encoding="utf-8", errors="replace").splitlines()
                if "=PASS" in line or line.startswith(("PLAIN_PROFILE=", "EXT_PROFILE=", "SQLITE_SOURCE="))],
        }
    (output / "summary.json").write_text(json.dumps(summary, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps(summary, ensure_ascii=False))
    return 1 if any(p["exit"] for p in summary["probes"].values()) else 0


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--classpath-xml", type=Path, required=True)
    parser.add_argument("--ext-root", type=Path, required=True)
    parser.add_argument("--fat-jar", type=Path, required=True)
    parser.add_argument("--java-home", type=Path, default=Path("C:/Program Files/Java/jdk-17"))
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--expect-ext-policy", choices=["false", "true"], default="false")
    raise SystemExit(run(parser.parse_args()))
