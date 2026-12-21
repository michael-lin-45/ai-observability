"""Verify TOK authorization and Collector intake using a private executable backend."""
import argparse
import base64
import datetime as dt
import hashlib
import http.cookiejar
import json
import os
from pathlib import Path
import secrets
import socket
import subprocess
import time
import urllib.error
import urllib.parse
import urllib.request
import zipfile


def free_port():
    with socket.socket() as listener:
        listener.bind(("127.0.0.1", 0))
        return listener.getsockname()[1]


class Client:
    def __init__(self, port):
        self.url = f"http://127.0.0.1:{port}"
        self.http = urllib.request.build_opener(
            urllib.request.ProxyHandler({}),
            urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()),
        )

    def call(self, path, body=None, headers=None):
        request = urllib.request.Request(self.url + path, body, headers or {})
        try:
            with self.http.open(request, timeout=10) as response:
                return response.status, json.load(response)
        except urllib.error.HTTPError as error:
            return error.code, json.load(error)

    def csrf(self):
        status, body = self.call("/api/v1/auth/csrf")
        assert status == 200, ("csrf", status)
        return {body["data"]["headerName"]: body["data"]["token"]}

    def login(self, username, password):
        form = urllib.parse.urlencode(dict(username=username, password=password)).encode()
        status, _ = self.call("/api/v1/auth/login", form, self.csrf())
        assert status == 200, ("login", status)

    def post(self, path, body, headers=None):
        return self.call(path, json.dumps(body).encode(), {
            "Content-Type": "application/json", **(self.csrf() if headers is None else headers),
        })



def check_collector(args, output, env, backend_port, operator, mode, report, probe_id=None):
    standard = mode == "standard"
    first_case = 1 if standard else 4
    source_config = args.standard_config if standard else args.native_config
    raw = source_config.read_bytes()
    config_text = raw.decode("utf-8")
    bindings = ({"0.0.0.0:4317": "127.0.0.1:", "0.0.0.0:4318": "127.0.0.1:",
                 "127.0.0.1:9464": "127.0.0.1:", "127.0.0.1:13133": "127.0.0.1:",
                 "port: 8887": "port: "} if standard else
                {"127.0.0.1:19319": "127.0.0.1:", "127.0.0.1:19318": "127.0.0.1:", "port: 19320": "port: "})
    ports = {}
    for endpoint, prefix in bindings.items():
        port = free_port()
        while port == backend_port or port in ports.values():
            port = free_port()
        ports[endpoint] = port
        assert config_text.count(endpoint) == 1, ("unique bound endpoint", mode, endpoint)
        config_text = config_text.replace(endpoint, prefix + str(port))
    token_name = "OBS_INGEST_TOKEN" if standard else "OBS_E2E_INGEST_TOKEN"
    assert "Bearer $" + "{env:" + token_name + "}" in config_text
    if standard:
        assert config_text.count("http://127.0.0.1:9090") == 1
        config_text = config_text.replace("http://127.0.0.1:9090", f"http://127.0.0.1:{backend_port}")
    config = output / (mode + "-collector.yaml")
    config.write_bytes(config_text.encode("utf-8"))
    collector_env = {name: value for name, value in env.items()
                     if not name.startswith("OBS_")}
    collector_env[token_name] = env["OBS_INGEST_TOKEN"]
    collector_env["OBS_NATIVE_PLATFORM_URL"] = f"http://127.0.0.1:{backend_port}"
    port = ports["0.0.0.0:4318" if standard else "127.0.0.1:19318"]
    with (output / (mode + "-collector.log")).open("wb") as log:
        process = subprocess.Popen([str(args.collector.resolve()), "--config", str(config)],
                                   cwd=output, env=collector_env, stdout=log, stderr=subprocess.STDOUT)
        try:
            deadline = time.monotonic() + 60
            while True:
                try:
                    with socket.create_connection(("127.0.0.1", port), timeout=1):
                        break
                except OSError:
                    if process.poll() is not None or time.monotonic() > deadline:
                        raise RuntimeError("Private Collector did not become ready: " + mode)
                    time.sleep(0.5)

            def attribute(key, value):
                return {"key": key, "value": {"stringValue": value}}

            trace_id, span_id = secrets.token_hex(16), secrets.token_hex(8)
            now = time.time_ns()
            stamp = dt.datetime.fromtimestamp(now / 1e9, dt.timezone.utc)
            value = 419.0 if standard else 563.0
            metric_id = "RUN-011" if standard else "RUN-012"
            token_type = "input" if standard else "output"
            model = "spl-collector-" + mode + ("-" + probe_id if probe_id else "")
            resource = {"attributes": [attribute("service.name", "mobile-ai-bank-agent"),
                                       attribute("obs.system.key", "mbank-demo")]}
            metric = {"name": "gen_ai.client.token.usage", "unit": "{token}",
                      "sum": {"dataPoints": [{"attributes": [attribute("gen_ai.token.type", token_type),
                                                           attribute("gen_ai.request.model", model)],
                                             "startTimeUnixNano": str(now - 60_000_000_000),
                                             "timeUnixNano": str(now), "asDouble": value}],
                              "isMonotonic": True, "aggregationTemporality": 1}}
            span = {"traceId": trace_id, "spanId": span_id, "name": "L0-DomainRouter", "kind": 2,
                    "startTimeUnixNano": str(now), "endTimeUnixNano": str(now + 120000000), "status": {"code": 1}}
            marker = "spl-tok-" + trace_id
            entry = {"traceId": trace_id, "spanId": span_id, "timeUnixNano": str(now),
                     "severityNumber": 9, "severityText": "INFO", "body": {"stringValue": marker}}
            destination = Client(port)
            for offset, (signal, envelope, nested, items, sample) in enumerate((
                ("metrics", "resourceMetrics", "scopeMetrics", "metrics", metric),
                ("traces", "resourceSpans", "scopeSpans", "spans", span),
                ("logs", "resourceLogs", "scopeLogs", "logRecords", entry),
            )):
                report["active_case"] = f"TOK-E{first_case + offset:02}"
                status, _ = destination.post("/v1/" + signal, {envelope: [{
                    "resource": resource, nested: [{"scope": {"name": "spl-tok-" + mode}, items: [sample]}]
                }]}, {})
                assert status == 200, ("collector intake", mode, signal, status)

            def await_data(path, predicate):
                deadline = time.monotonic() + 50
                while True:
                    status, reply = operator.call(path)
                    if status == 200 and reply["code"] == 0 and predicate(reply["data"]):
                        return reply["data"]
                    if time.monotonic() > deadline:
                        raise AssertionError(("authorized readback", mode, path, status, reply.get("code")))
                    time.sleep(1)

            window = {"systemKey": "mbank-demo", "from": (stamp - dt.timedelta(minutes=10)).isoformat(),
                      "to": (stamp + dt.timedelta(minutes=10)).isoformat()}
            query = dict(window, metricId=metric_id, step="5m", **{"tag.model": model})
            report["active_case"] = f"TOK-E{first_case:02}"
            result = await_data("/api/v1/metrics/query?" + urllib.parse.urlencode(query), lambda body:
                                any(point["value"] == value and point["systemKey"] == "mbank-demo"
                                    for point in body["points"]))
            report["active_case"] = f"TOK-E{first_case + 1:02}"
            trace = await_data("/api/v1/traces/" + trace_id, lambda body: body["traceId"] == trace_id)
            assert trace["systemKey"] == "mbank-demo"
            assert any(item["spanId"] == span_id for item in trace["collectedSpans"])
            report["active_case"] = f"TOK-E{first_case + 2:02}"
            log_data = await_data("/api/v1/logs?" + urllib.parse.urlencode(dict(window, traceId=trace_id, q=marker)),
                                  lambda body: body["totalElements"] == 1)
            assert log_data["applied_systems"] == ["mbank-demo"]
            assert log_data["content"][0]["traceId"] == trace_id
            assert log_data["content"][0]["systemKey"] == "mbank-demo"
            report["collector_" + mode] = {
                "pid": process.pid, "config_sha256": hashlib.sha256(config.read_bytes()).hexdigest(),
                "source_config_sha256": hashlib.sha256(raw).hexdigest(),
                "token_environment": token_name, "destination_port": backend_port, "intake_port": port,
                "metric_id": metric_id, "probe_model": model, "metric_value": value, "metric_timestamp": stamp.isoformat(),
                "api_metric_source": result["source"], "trace_id": trace_id,
                "span_id": span_id, "system": trace["systemKey"], "authorized_logs": 1,
            }
            report.pop("active_case", None)
        finally:
            process.terminate()
            try:
                process.wait(timeout=15)
            except subprocess.TimeoutExpired:
                process.kill()
                process.wait()



def verify_collector_facts(jar, output, report, environ):
    """Compare the authorized API results to the same receiver's durable fact store."""
    cases = [report[key] for key in ("collector_standard", "collector_native") if key in report]
    if not cases:
        return
    with zipfile.ZipFile(jar) as boot:
        library = next(name for name in boot.namelist() if name.startswith("BOOT-INF/lib/h2-") and name.endswith(".jar"))
        embedded = output / "h2-verification.jar"
        embedded.write_bytes(boot.read(library))
    database = (output / "data/observability").as_posix()
    sql = """SELECT system_key, metric_id, metric_value, window_end, tags_json
             FROM metric_fact WHERE metric_id IN ('RUN-011', 'RUN-012')
             AND system_key = 'mbank-demo' AND metric_value IN (419, 563)"""
    process = subprocess.run(
        ["java", "-Xmx192m", "-cp", str(embedded), "org.h2.tools.Shell",
         "-url", "jdbc:h2:file:" + database + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;ACCESS_MODE_DATA=r;IFEXISTS=TRUE",
         "-user", "sa", "-sql", sql], env=environ, capture_output=True, text=True, check=True, timeout=45,
    )
    rows = []
    for line in process.stdout.splitlines():
        fields = [value.strip() for value in line.split("|")]
        if len(fields) == 5 and fields[0] == "mbank-demo":
            system, metric, value, time_end, tags = fields
            if time_end:
                rows.append({"system": system, "metric_id": metric, "value": float(value),
                             "window_end": time_end, "tags": json.loads(tags)})
    for case in cases:
        report["active_case"] = "TOK-E01" if case["metric_id"] == "RUN-011" else "TOK-E04"
        expected_model = case["probe_model"]
        matched = [row for row in rows if row["metric_id"] == case["metric_id"]
                   and row["value"] == case["metric_value"] and row["tags"].get("model") == expected_model]
        assert len(matched) == 1, ("durable fact", case["metric_id"], len(matched))
        # H2 displays the UTC Instant as a timestamp without a zone in this tool.
        sent = dt.datetime.fromisoformat(case["metric_timestamp"])
        stored = dt.datetime.fromisoformat(matched[0]["window_end"]).replace(tzinfo=dt.timezone.utc)
        assert abs((sent - stored).total_seconds()) < 0.001, ("durable timestamp", case["metric_id"])
        case["stored_fact"] = matched[0]
        report.pop("active_case", None)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("jar", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--probe-id", help="Unique suffix for this rehearsal window")
    parser.add_argument("--collector", type=Path)
    parser.add_argument("--standard-config", type=Path)
    parser.add_argument("--native-config", type=Path)
    args = parser.parse_args()
    if args.collector and not (args.standard_config and args.native_config):
        parser.error("--collector requires both Collector configuration paths")
    jar = args.jar.resolve(strict=True)
    output = args.output.resolve()
    output.mkdir(parents=True, exist_ok=False)
    with zipfile.ZipFile(jar) as package:
        assert "BOOT-INF/classes/com/observability/security/MustChangePasswordFilter.class" in package.namelist()
    with jar.open("rb") as file:
        jar_sha = hashlib.file_digest(file, "sha256").hexdigest()
    port, redis_port = free_port(), free_port()
    while port == redis_port:
        redis_port = free_port()
    admin_password, new_password, operator_password, operator_new_password = [
        "Aa!9-" + secrets.token_urlsafe(24) for _ in range(4)
    ]
    management_port = free_port()
    while management_port in (port, redis_port):
        management_port = free_port()
    token = secrets.token_urlsafe(40)
    operations_password = "Aa!9-" + secrets.token_urlsafe(24)
    env = {name: value for name, value in os.environ.items()
           if not name.startswith(("OBS_", "OBSERVABILITY_", "SPRING_", "OTEL_", "BANK_", "LLM_",
                                   "JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS"))} | {
        "OBS_BOOTSTRAP_ADMIN_USERNAME": "spl-private-admin",
        "OBS_BOOTSTRAP_ADMIN_PASSWORD": admin_password,
        "OBS_INGEST_TOKEN": token,
        "OBS_ACTUATOR_USERNAME": "spl-private-operations",
        "OBS_ACTUATOR_PASSWORD": operations_password,
        "OBS_REDIS_PORT": str(redis_port),
        "OBS_DEMO_SEED_SYSTEMS": "true",  # These probes assert registered mbank-demo traffic.
        "OBS_METRIC_QUERY_SOURCE": "sql",
        "OBS_ALERT_SCHEDULER_ENABLED": "false",
        "OBSERVABILITY_METRICS_CACHE_ENABLED": "false",
    }
    java_args = ["java", "-Duser.timezone=UTC", "-Xms128m", "-Xmx640m", "-jar", str(jar), f"--server.port={port}",
                 f"--management.server.port={management_port}", "--management.endpoint.health.probes.enabled=true",
                 "--management.endpoint.shutdown.enabled=true",
                 "--management.endpoints.web.exposure.include=health,info,metrics,shutdown",
                 "--spring.config.location=classpath:/application.yml"]
    report = {"jar_sha256": jar_sha, "port": port}
    with (output / "backend.log").open("wb") as log:
        process = subprocess.Popen(java_args, cwd=output, env=env, stdout=log, stderr=subprocess.STDOUT)
        try:
            admin = Client(port)
            management = Client(management_port)
            basic = base64.b64encode(("spl-private-operations:" + operations_password).encode()).decode()
            deadline = time.monotonic() + 220
            while True:
                try:
                    readiness, health = management.call("/actuator/health/readiness", headers={"Authorization": "Basic " + basic})
                    if readiness == 200 and health.get("status") == "UP":
                        report["readiness"] = "UP"
                        break
                    if time.monotonic() > deadline:
                        raise RuntimeError("Readiness endpoint did not report UP")
                    time.sleep(1)
                except (urllib.error.URLError, AssertionError):
                    if process.poll() is not None or time.monotonic() > deadline:
                        raise RuntimeError("Private executable did not become ready")
                    time.sleep(1)
            catalog = "/api/v1/metrics/catalog"
            report["active_case"] = "TOK-P01"
            admin.login("spl-private-admin", admin_password)
            me_status, me = admin.call("/api/v1/auth/me")
            catalog_first_status, denied = admin.call(catalog)
            assert (me_status, me["data"]["mustChangePassword"], catalog_first_status) == (200, True, 403)
            report["TOK-P01"] = {
                "me": me_status, "must_change_password": True, "business": catalog_first_status,
                "denial_code": denied.get("code"), "filter_in_executable": True,
            }
            report.pop("active_case", None)
            change_path = "/api/v1/auth/change-password"
            assert admin.post(change_path, {"oldPassword": admin_password, "newPassword": new_password})[0] == 200
            admin.login("spl-private-admin", new_password)
            defaults = admin.call(catalog)
            full = admin.call(catalog + "?includeLow=true")
            assert defaults[0] == full[0] == 200
            sizes = len(defaults[1]["data"]), len(full[1]["data"])
            assert sizes == (93, 99), sizes
            report["catalog"] = {"default": sizes[0], "includeLow": sizes[1]}

            report["active_case"] = "TOK-P02"
            status, created = admin.post("/api/v1/security/users", {
                "username": "spl-private-reader", "displayName": "SPL private reader",
                "password": operator_password, "roles": ["VIEWER"],
            })
            assert status in (200, 201) and created["code"] == 0, ("create viewer", status)
            scope_status, scope = admin.post("/api/v1/admin/system-scope", {
                "userId": created["data"]["id"], "systemKey": "mbank-demo",
            })
            assert scope_status == 200 and scope["data"]["systemKeys"] == ["mbank-demo"], ("grant", scope_status)

            operator = Client(port)
            operator.login("spl-private-reader", operator_password)
            assert operator.post(change_path, {
                "oldPassword": operator_password, "newPassword": operator_new_password,
            })[0] == 200
            operator.login("spl-private-reader", operator_new_password)
            status, me = operator.call("/api/v1/auth/me")
            assert status == 200 and me["data"]["mustChangePassword"] is False
            assert me["data"]["readableSystemKeys"] == ["mbank-demo"]

            def attribute(key, value):
                return {"key": key, "value": {"stringValue": value}}

            now = time.time_ns()
            node = {"name": "gen_ai.client.token.usage", "unit": "{token}",
                    "sum": {"dataPoints": [{"attributes": [attribute("gen_ai.token.type", "input")],
                        "startTimeUnixNano": str(now - 60_000_000_000),
                        "timeUnixNano": str(now), "asDouble": 271.0}],
                        "aggregationTemporality": 1, "isMonotonic": True}}
            payload = {"resourceMetrics": [{
                "resource": {"attributes": [attribute("service.name", "mobile-ai-bank-agent"),
                                            attribute("obs.system.key", "mbank-demo")]},
                "scopeMetrics": [{"scope": {"name": "spl-auth-acceptance"}, "metrics": [node]}],
            }]}
            status, ingested = admin.post("/v1/metrics", payload, {"Authorization": f"Bearer {token}"})
            assert status == 200 and ingested["code"] == 0, ("ingest", status, ingested.get("code"))

            def query(start, end, system_key="mbank-demo"):
                params = {"metricId": "RUN-011", "systemKey": system_key,
                          "from": start.isoformat(), "to": end.isoformat(), "step": "5m"}
                return operator.call("/api/v1/metrics/query?" + urllib.parse.urlencode(params))

            at = dt.datetime.fromtimestamp(now / 1e9, dt.timezone.utc)
            deadline = time.monotonic() + 35
            while True:
                status, data = query(at - dt.timedelta(minutes=10), at + dt.timedelta(minutes=10))
                assert status == 200 and data["code"] == 0, ("authorized query", status, data.get("code"))
                points = data["data"]["points"]
                if points or time.monotonic() > deadline:
                    break
                time.sleep(1)
            assert data["meta"]["applied_systems"] == ["mbank-demo"]
            assert len(points) == 1 and points[0]["systemKey"] == "mbank-demo" and points[0]["value"] == 271.0, (
                "authorized point", len(points), data["data"]["status"]
            )
            status, empty = query(at - dt.timedelta(hours=2), at - dt.timedelta(hours=1))
            assert status == 200 and empty["code"] == 0 and empty["data"]["points"] == []
            report["TOK-P02"] = {
                "me": 200, "must_change_password": False, "systems": ["mbank-demo"],
                "data_status": 200, "point_value": 271, "empty_status": status, "empty_points": 0,
            }
            report.pop("active_case", None)
            if args.collector:
                for mode in ("standard", "native"):
                    check_collector(args, output, env, port, operator, mode, report, args.probe_id)
            # Windows terminate() stops the JVM before H2 can flush its file.
            shutdown, _ = management.post("/actuator/shutdown", {}, {"Authorization": "Basic " + basic})
            assert shutdown == 200, ("private backend shutdown", shutdown)
            assert process.wait(timeout=60) == 0, "private backend did not exit cleanly"
            report["shutdown"] = {"http": shutdown, "exit": process.returncode}
        except Exception:
            if "active_case" in report:
                report["failed_case"] = report.pop("active_case")
            raise
        finally:
            if process.poll() is None:
                process.terminate()
                try:
                    process.wait(timeout=30)
                except subprocess.TimeoutExpired:
                    process.kill()
                    process.wait()
            report["terminated_owned_pid"] = process.pid
            try:
                if "shutdown" in report:
                    verify_collector_facts(jar, output, report, {k: v for k, v in env.items() if not k.startswith("OBS_")})
            except Exception:
                if "active_case" in report:
                    report["failed_case"] = report.pop("active_case")
                raise
            finally:
                (output / "result.json").write_text(json.dumps(report, indent=2), encoding="utf-8")


if __name__ == "__main__":
    main()
