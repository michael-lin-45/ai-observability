"""Strict EVT-10 v2 projections. Never infer execution identity or instrumenter.

The caller must supply independent execution expectations before platform reads.
Legacy six-column SQL exports and status-less tap summaries are insufficient.
"""
import argparse
import csv
from datetime import datetime, timezone
from decimal import Decimal
import hashlib
import io
import json
from pathlib import Path
import re
import stat

from jiuwen_evt10_span_oracle import OracleFailure, parse_epoch, require, validate_spec


EXECUTION = ("identity", "attempt", "phase")


def pairs(items):
    result = {}
    for key, value in items:
        require(key not in result, "JSON: duplicate key")
        result[key] = value
    return result


def decode(raw):
    return json.loads(raw.decode("utf-8-sig"), object_pairs_hook=pairs,
                      parse_float=Decimal,
                      parse_constant=lambda _: require(False, "JSON: nonfinite value"))


def digest(raw):
    return hashlib.sha256(raw).hexdigest()


def stable_read(path):
    before = path.stat()
    raw = path.read_bytes()
    after = path.stat()
    require((before.st_size, before.st_mtime_ns) == (after.st_size, after.st_mtime_ns)
            and digest(path.read_bytes()) == digest(raw), "input changed during read")
    return raw


def nonempty(value, field):
    require(type(value) is str and bool(value.strip()) and value == value.strip(), field + ": missing/invalid text")
    return value


def hexadecimal(value, size, field):
    nonempty(value, field)
    require(re.fullmatch("[0-9a-f]{" + str(size) + "}", value) is not None
            and value != "0" * size, field + ": invalid hex identity")
    return value


def mapping_config(value):
    require(isinstance(value, dict) and set(value) == {"schema_version", "execution_attributes"},
            "mapping: exact schema required")
    require(type(value["schema_version"]) is int and value["schema_version"] == 1,
            "mapping: unsupported version")
    fields = value["execution_attributes"]
    require(isinstance(fields, dict) and set(fields) == set(EXECUTION), "mapping: execution keys required")
    for key in EXECUTION:
        nonempty(fields[key], "mapping attribute")
    require(len(set(fields.values())) == 3, "mapping: independent attributes required")
    return fields


def attributes(value):
    if type(value) is str:
        value = decode(value.encode("utf-8"))
    require(isinstance(value, dict), "attributes: object required")
    return value


def execution(attrs, mapping):
    require(all(key in attrs for key in mapping.values()), "execution: source attributes missing")
    identity = nonempty(attrs[mapping["identity"]], "execution identity")
    phase = nonempty(attrs[mapping["phase"]], "execution phase")
    attempt = attrs[mapping["attempt"]]
    require(type(attempt) is int or type(attempt) is str and re.fullmatch("[1-9][0-9]*", attempt),
            "execution: attempt must be a positive integer")
    attempt = int(attempt)
    require(attempt > 0, "execution: attempt must be positive")
    return {"identity": identity, "phase": phase, "attempt": attempt}


def row(trace, span, parent, service, scope, start, end, status, unit, attrs, mapping):
    require(status in ("UNSET", "OK", "ERROR"), "status: explicit source code required")
    begin = parse_epoch(start, unit, "start")
    finish = parse_epoch(end, unit, "end")
    require(finish >= begin, "time: end precedes start")
    result = execution(attrs, mapping)
    result.update(trace_id=hexadecimal(trace, 32, "trace"), span_id=hexadecimal(span, 16, "span"),
                  parent_span_id=None if parent in (None, "", "0" * 16)
                  else hexadecimal(parent, 16, "parent"),
                  service=nonempty(service, "service"), instrumentation_scope=nonempty(scope, "scope"),
                  start_time=str(begin), end_time=str(finish), status_code=status)
    return result


def platform_rows(raw, mapping, time_unit, source_envelope=False):
    reader = csv.reader(io.StringIO(raw.decode("utf-8-sig"), newline=""))
    try:
        header = [name.strip().lower() for name in next(reader)]
    except StopIteration as error:
        raise OracleFailure("platform: empty CSV") from error
    require(len(header) == len(set(header)), "platform: duplicate column")
    required = {"trace_id", "span_id", "parent_span_id", "service_name", "attributes",
                "start_time", "end_time", "status_code", "instrumentation_scope"}
    if source_envelope:
        require(time_unit == "epoch_ns", "platform: source envelope requires epoch_ns")
        required = {"trace_id", "span_id", "parent_span_id", "service_name", "attributes", "status_code"}
    require(required <= set(header), "platform: missing time/status/scope or identity columns")
    result = []
    for values in reader:
        require(len(values) == len(header), "platform: CSV row width mismatch")
        data = dict(zip(header, values))
        attrs = attributes(data["attributes"])
        if source_envelope:
            metadata = attrs.get("obs.otlp.source.v1")
            require(isinstance(metadata, dict) and type(metadata.get("version")) is int
                    and metadata["version"] == 1, "platform: source envelope v1 missing")
            require(set(metadata) == {"version", "trace_id", "span_id", "parent_span_id",
                    "instrumentation_scope", "scope_version", "start_time_unix_nano",
                    "end_time_unix_nano", "status_code"}, "platform: source envelope schema mismatch")
            require(metadata["scope_version"] is None or type(metadata["scope_version"]) is str,
                    "platform: invalid source scope version")
            require(metadata["trace_id"] == data["trace_id"] and metadata["span_id"] == data["span_id"]
                    and (metadata["parent_span_id"] or "0" * 16) == (data["parent_span_id"] or "0" * 16)
                    and metadata["status_code"] == data["status_code"], "platform: source envelope binding mismatch")
            for key in ("start_time_unix_nano", "end_time_unix_nano"):
                value = metadata[key]
                require(type(value) is str and re.fullmatch("0|[1-9][0-9]{0,19}", value)
                        and int(value) <= 2**64 - 1, "platform: invalid source nanoseconds")
            data.update(instrumentation_scope=metadata["instrumentation_scope"],
                        start_time=metadata["start_time_unix_nano"], end_time=metadata["end_time_unix_nano"])
        result.append(row(data["trace_id"], data["span_id"], data["parent_span_id"], data["service_name"],
                          data["instrumentation_scope"], data["start_time"], data["end_time"],
                          data["status_code"], time_unit, attrs, mapping))
    require(bool(result), "platform: no rows")
    return result


def source_rows(raw, mapping, label):
    result = []
    for line in raw.splitlines():
        require(bool(line.strip()), "source: empty JSONL record")
        batch = decode(line)
        require(isinstance(batch, dict) and batch.get("label") == label,
                "source: foreign tap label")
        spans = batch.get("spans")
        require(isinstance(spans, list), "source: spans list required")
        for data in spans:
            required = {"traceId", "spanId", "parentSpanId", "serviceName", "_scope",
                        "startNanos", "endNanos", "statusCode", "attributes"}
            require(isinstance(data, dict) and required <= set(data),
                    "source: incomplete raw tap span (explicit status required)")
            result.append(row(data["traceId"], data["spanId"], data["parentSpanId"], data["serviceName"],
                              data["_scope"], data["startNanos"], data["endNanos"], data["statusCode"],
                              "epoch_ns", attributes(data["attributes"]), mapping))
    require(bool(result), "source: no spans")
    return result


def freeze(plan_raw, manifest_raw, run_id, destination, forbidden):
    plan = decode(plan_raw)
    validate_spec(plan)
    hexadecimal(plan["trace_id"], 32, "spec trace")
    require(plan["unit"] == "epoch_ns", "spec: these converters require epoch_ns")
    require(re.fullmatch("[a-zA-Z0-9_.-]{1,128}", run_id) is not None, "freeze: invalid run identity")
    require(bool(forbidden) and all(not path.exists() for path in forbidden),
            "freeze: platform capture already exists or no capture paths declared")
    # The manifest is copied/hashed, never edited to pretend the release changed.
    require(isinstance(decode(manifest_raw), dict), "freeze: release manifest object required")
    destination.mkdir(parents=True, exist_ok=False)
    spec = destination / "spec.json"
    manifest = destination / "release-manifest.json"
    spec.write_bytes(plan_raw)
    manifest.write_bytes(manifest_raw)
    spec.chmod(stat.S_IREAD)
    manifest.chmod(stat.S_IREAD)
    require(all(not path.exists() for path in forbidden), "freeze: capture appeared during freeze")
    receipt = {"phase": "frozen-before-platform-read", "frozenAt": datetime.now(timezone.utc).isoformat(),
               "runId": run_id, "specPath": str(spec.resolve()), "specSha256": digest(plan_raw),
               "manifestPath": str(manifest.resolve()), "manifestSha256": digest(manifest_raw),
               "declaredAbsentPlatformPaths": [str(p.resolve()) for p in forbidden],
               "scope": "hash/order binding only; independent execution-plan provenance needs separate review"}
    with (destination / "freeze.json").open("x", encoding="utf-8") as stream:
        json.dump(receipt, stream, indent=2)
    return receipt



def check_frozen(directory, manifest_path, run_id, forbidden, freeze_sha256):
    """Read-only admission, not execution provenance or native acceptance.

    The anchor must come from the original freeze, never be recomputed from a
    possibly replaced receipt at launch. Call under the owner's run lock before
    reading this round's platform results; unrelated preSQL is not a result read.
    """
    require(re.fullmatch(r"[0-9a-fA-F]{64}", freeze_sha256 or "") is not None,
            "admission: original freeze hash required")
    require(directory.is_dir() and not directory.is_symlink()
            and not (getattr(directory.lstat(), "st_file_attributes", 0)
                     & getattr(stat, "FILE_ATTRIBUTE_REPARSE_POINT", 0)),
            "admission: frozen directory missing or redirected")
    directory = directory.resolve()
    control = [directory / name for name in ("freeze.json", "spec.json", "release-manifest.json")]
    require(all(path.is_file() and not path.is_symlink() for path in control),
            "admission: frozen input missing or redirected")
    freeze_raw = stable_read(control[0])
    require(digest(freeze_raw) == freeze_sha256.lower(), "admission: freeze receipt hash mismatch")
    receipt = decode(freeze_raw)
    fields = {"phase", "frozenAt", "runId", "specPath", "specSha256", "manifestPath",
              "manifestSha256", "declaredAbsentPlatformPaths", "scope"}
    require(isinstance(receipt, dict) and set(receipt) == fields, "admission: freeze receipt schema mismatch")
    require(receipt["phase"] == "frozen-before-platform-read", "admission: invalid freeze phase")
    parse_epoch(receipt["frozenAt"], "iso", "admission freeze time")
    require(re.fullmatch(r"[a-zA-Z0-9_.-]{1,128}", run_id or "") is not None
            and receipt["runId"] == run_id, "admission: wrong round identity")
    require(type(receipt["specPath"]) is str and type(receipt["manifestPath"]) is str
            and Path(receipt["specPath"]).resolve() == control[1]
            and Path(receipt["manifestPath"]).resolve() == control[2],
            "admission: frozen path binding mismatch")
    spec_raw, frozen_manifest_raw = stable_read(control[1]), stable_read(control[2])
    require(digest(spec_raw) == receipt["specSha256"], "admission: spec changed after freeze")
    require(digest(frozen_manifest_raw) == receipt["manifestSha256"],
            "admission: manifest changed after freeze")
    require(manifest_path.is_file() and not manifest_path.is_symlink(),
            "admission: current release manifest missing or redirected")
    current_manifest_raw = stable_read(manifest_path)
    require(digest(current_manifest_raw) == receipt["manifestSha256"],
            "admission: current release differs from frozen release")
    plan = decode(spec_raw)
    validate_spec(plan)
    hexadecimal(plan["trace_id"], 32, "admission spec trace")
    require(plan["unit"] == "epoch_ns", "admission: unsupported converter unit")
    declared = receipt["declaredAbsentPlatformPaths"]
    require(isinstance(declared, list) and bool(declared)
            and all(type(path) is str and Path(path).is_absolute() for path in declared),
            "admission: current result paths missing")
    declared = [str(Path(path).resolve()) for path in declared]
    actual = [str(path.resolve()) for path in forbidden]
    require(bool(actual) and len(set(actual)) == len(actual)
            and len(set(declared)) == len(declared) and set(actual) == set(declared),
            "admission: current result path set differs from freeze")
    require(all(not path.exists() and not path.is_symlink() for path in forbidden),
            "admission: current platform result already exists")
    # Recheck control bytes after path checks. The owner still owns launch locking.
    require(digest(stable_read(control[0])) == freeze_sha256.lower()
            and digest(stable_read(control[1])) == digest(spec_raw)
            and digest(stable_read(control[2])) == digest(frozen_manifest_raw)
            and digest(stable_read(manifest_path)) == digest(current_manifest_raw),
            "admission: input changed during verification")
    return {"verdict": "FROZEN_INPUTS_MATCH_SOURCE_REVIEW_REQUIRED",
            "checkedAt": datetime.now(timezone.utc).isoformat(), "runId": run_id,
            "traceId": plan["trace_id"], "freezeReceiptSha256": digest(freeze_raw),
            "specSha256": digest(spec_raw), "manifestSha256": digest(current_manifest_raw),
            "declaredAbsentPlatformPaths": declared,
            "scope": "hash/round/order admission only; independent execution source and owner run lock remain required; no native/five-round acceptance"}

def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="command", required=True)
    for name in ("platform", "source"):
        command = sub.add_parser(name)
        for field in ("input", "mapping", "output", "receipt"):
            command.add_argument("--" + field, type=Path, required=True)
        if name == "platform":
            command.add_argument("--time-unit", choices=("iso", "epoch_ns", "epoch_ms", "epoch_s"), required=True)
            command.add_argument("--source-envelope-v1", action="store_true",
                                 help="Read opt-in backend typed OTLP provenance from persisted attributes; no legacy fallback")
        else:
            command.add_argument("--label", required=True)
    command = sub.add_parser("freeze")
    for field in ("plan", "manifest", "output-dir"):
        command.add_argument("--" + field, type=Path, required=True)
    command.add_argument("--run-id", required=True)
    command.add_argument("--platform-path", action="append", type=Path, required=True)
    command = sub.add_parser("check-frozen")
    for field in ("frozen-dir", "manifest", "receipt"):
        command.add_argument("--" + field, type=Path, required=True)
    command.add_argument("--run-id", required=True)
    command.add_argument("--freeze-sha256", required=True)
    command.add_argument("--platform-path", action="append", type=Path, required=True)
    args = parser.parse_args(argv)
    try:
        if args.command == "check-frozen":
            require(not args.receipt.exists() and not args.receipt.is_symlink(),
                    "admission: refusing receipt overwrite")
            require(not args.receipt.resolve().is_relative_to(args.frozen_dir.resolve()),
                    "admission: output receipt must be outside frozen inputs")
            receipt = check_frozen(args.frozen_dir, args.manifest, args.run_id,
                                   args.platform_path, args.freeze_sha256)
            with args.receipt.open("x", encoding="utf-8") as stream:
                json.dump(receipt, stream, indent=2)
            print(receipt["verdict"])
            return 0
        if args.command == "freeze":
            freeze(stable_read(args.plan), stable_read(args.manifest), args.run_id, args.output_dir, args.platform_path)
            print("SPEC_FROZEN_PROVENANCE_REVIEW_REQUIRED")
            print("FREEZE_RECEIPT_SHA256=" + digest(stable_read(args.output_dir / "freeze.json")))
            return 0
        require(not args.output.exists() and not args.receipt.exists(), "output: refusing overwrite")
        require(args.output.resolve() != args.receipt.resolve(), "output: rows and receipt paths must differ")
        raw, mapping_raw = stable_read(args.input), stable_read(args.mapping)
        mapping = mapping_config(decode(mapping_raw))
        rows = (platform_rows(raw, mapping, args.time_unit, args.source_envelope_v1) if args.command == "platform"
                else source_rows(raw, mapping, args.label))
        with args.output.open("x", encoding="utf-8") as stream:
            json.dump(rows, stream, indent=2)
        receipt = {"verdict": "CONVERTED_ROWS_ONLY", "origin": args.command, "rows": len(rows),
                   "inputSha256": digest(raw), "mappingSha256": digest(mapping_raw),
                   "outputSha256": digest(args.output.read_bytes()), "outputTimeUnit": "epoch_ns",
                   "scope": "field projection only; not oracle/native acceptance"}
        if args.command == "platform":
            receipt["platformFormat"] = "source-envelope-v1" if args.source_envelope_v1 else "explicit-columns"
        with args.receipt.open("x", encoding="utf-8") as stream:
            json.dump(receipt, stream, indent=2)
        print("CONVERTED_ROWS_ONLY")
        return 0
    except (OracleFailure, OSError, ValueError, TypeError) as error:
        # No raw rows, attributes, credentials, model text or arbitrary exception values.
        print("REJECTED: " + (str(error) if isinstance(error, OracleFailure) else type(error).__name__))
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
