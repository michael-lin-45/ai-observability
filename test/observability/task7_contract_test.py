"""Task 7 static contracts for public ingest, probes, and migration call sites.

These tests deliberately describe the post-migration boundary.  They are
small, dependency-free, and safe to run before a backend or nginx runtime is
available; runtime checks remain explicit BLOCKED_ENV evidence in the Task 7
report when the tools/services are absent.
"""

from pathlib import Path
import re
import unittest


ROOT = Path(__file__).resolve().parents[2]
SIBLING_UI = ROOT.parent / "mobile-ai-bank-ui"


class Task7ContractTest(unittest.TestCase):
    def read(self, relative: str) -> str:
        return (ROOT / relative).read_text(encoding="utf-8")

    def test_nginx_exposes_only_exact_public_post_aliases(self) -> None:
        api = self.read("scripts/deploy/nginx/bank-demo-api.conf")
        http = self.read("scripts/deploy/nginx/bank-demo-http.conf")

        self.assertIn("location = /obs-api/api/v1/public/business-events", api)
        self.assertIn("location = /obs-api/api/v1/public/answer-feedback", api)
        self.assertIn("location ^~ /obs-api/", api)
        self.assertNotRegex(api, r"location\s+/obs-api/\s*\{")
        self.assertEqual(2, len(re.findall(r"if \(\$request_method != POST\)", api)))
        self.assertEqual(2, len(re.findall(r"limit_req\s+zone=obs_public_ingest", api)))
        self.assertIn("client_max_body_size 64k", api)
        self.assertNotIn("limit_req_zone", api)

        self.assertIn("limit_req_zone $remote_addr", http)
        self.assertIn("zone=obs_public_ingest", http)
        self.assertNotIn("limit_req_zone", self.read("scripts/deploy/nginx/bank-demo.nginx.conf"))

    def test_each_public_alias_has_exact_method_path_and_proxy_target(self) -> None:
        api = self.read("scripts/deploy/nginx/bank-demo-api.conf")
        expected = {
            "/obs-api/api/v1/public/business-events":
                "http://127.0.0.1:9090/api/v1/public/business-events;",
            "/obs-api/api/v1/public/answer-feedback":
                "http://127.0.0.1:9090/api/v1/public/answer-feedback;",
        }
        for location, proxy_target in expected.items():
            block_match = re.search(
                rf"location = {re.escape(location)}\s*\{{(?P<body>.*?)\n\}}",
                api,
                re.DOTALL,
            )
            self.assertIsNotNone(block_match, location)
            body = block_match.group("body")
            self.assertEqual(1, body.count("if ($request_method != POST) { return 405; }"), location)
            self.assertEqual(1, body.count(f"proxy_pass {proxy_target}"), location)
            other_target = next(target for path, target in expected.items() if path != location)
            self.assertNotIn(f"proxy_pass {other_target}", body, location)

        catch_all = re.search(
            r"location \^~ /obs-api/\s*\{(?P<body>.*?)\n\}", api, re.DOTALL
        )
        self.assertIsNotNone(catch_all)
        self.assertIn("return 404;", catch_all.group("body"))
        self.assertRegex(api, r"location = /obs-api\s*\{\s*return 404;\s*\}")
        self.assertNotRegex(api, r"location\s+/obs-api/\s*\{")

    def test_legacy_backend_writes_are_not_anonymous_or_public_guarded(self) -> None:
        security = self.read(
            "observability/backend/src/main/java/com/observability/security/SecurityConfig.java"
        )
        guard = self.read(
            "observability/backend/src/main/java/com/observability/security/PublicIngestGuardFilter.java"
        )
        self.assertNotIn('new AntPathRequestMatcher("/api/v1/business-events", "POST")', security)
        self.assertNotIn('new AntPathRequestMatcher("/api/v1/ai/satisfaction", "POST")', security)
        self.assertNotRegex(
            security,
            r'requestMatchers\(HttpMethod\.POST,\s*"/api/v1/business-events"[^\n]*\)\.permitAll\(\)',
        )
        self.assertNotRegex(
            security,
            r'requestMatchers\(HttpMethod\.POST,\s*"/api/v1/ai/satisfaction"[^\n]*\)\.permitAll\(\)',
        )
        self.assertNotIn('"/api/v1/business-events",', guard)
        self.assertNotIn('"/api/v1/ai/satisfaction"', guard)
        self.assertIn("OBS_SESSION_READ", security)

    def test_frontend_and_fixture_use_semantic_public_endpoints(self) -> None:
        client = self.read("observability/frontend/src/api/client.js")
        fixture = self.read("test/observability/mobile-ui-fixtures.mjs")
        sibling_track = (SIBLING_UI / "src/lib/track.ts").read_text(encoding="utf-8")

        self.assertIn("client.post('/public/business-events'", client)
        self.assertIn("client.post('/public/answer-feedback'", client)
        self.assertIn("**/api/v1/public/business-events*", fixture)
        self.assertIn("**/api/v1/public/answer-feedback*", fixture)
        self.assertIn("/api/v1/public/business-events", sibling_track)
        self.assertIn("/api/v1/public/answer-feedback", sibling_track)
        self.assertNotIn("/api/v1/ai/satisfaction", sibling_track)

    def test_seed_and_e2e_feedback_preserve_answer_vs_session_semantics(self) -> None:
        seed = self.read("scripts/seed/business_seed.py")
        e2e = self.read("test/e2e_v2/e2e_v2.py")

        self.assertIn("DEFAULT_EVENTS = \"http://127.0.0.1:9090/api/v1/public/business-events\"", seed)
        self.assertRegex(
            seed,
            r"if message_id:[\s\S]{0,900}?/api/v1/public/answer-feedback",
        )
        self.assertIn("/api/v1/ai/satisfaction", e2e)
        self.assertIn("/api/v1/auth/csrf", e2e)
        self.assertIn("/api/v1/auth/login", e2e)
        self.assertIn("X-XSRF-TOKEN", e2e)

    def test_all_seed_entry_points_default_to_public_business_events(self) -> None:
        expected = "http://127.0.0.1:9090/api/v1/public/business-events"
        for relative in (
            "scripts/seed/full_e2e_seed.py",
            "scripts/seed/periodic_quarter_seed.py",
        ):
            text = self.read(relative)
            self.assertIn(f'DEFAULT_EVENTS = "{expected}"', text, relative)
            self.assertNotIn("/api/v1/business-events\"", text, relative)

    def test_management_probe_uses_independent_loopback_url(self) -> None:
        seed = self.read("scripts/seed/client_event_seed.py")
        self.assertIn(
            'DEFAULT_MANAGEMENT_HEALTH = "http://127.0.0.1:9092/actuator/health"',
            seed,
        )
        self.assertNotIn("parsed_events.hostname", seed)
        self.assertNotIn("urlunparse", seed)

    def test_nginx_deploy_rollback_covers_first_install_and_existing_file(self) -> None:
        deploy = self.read("scripts/deploy/deploy-obs-ui.py")
        self.assertIn(
            "rm -f /tmp/bank-demo.nginx.bak /tmp/bank-demo-api.bak /tmp/bank-demo-http.bak",
            deploy,
        )
        self.assertIn(
            "if [ -e /tmp/bank-demo-http.bak ]; then cp -p /tmp/bank-demo-http.bak "
            "/etc/nginx/conf.d/bank-demo-http.conf; else rm -f "
            "/etc/nginx/conf.d/bank-demo-http.conf; fi",
            deploy,
        )
        self.assertIn(
            "if [ -e /tmp/bank-demo-api.bak ]; then cp -p /tmp/bank-demo-api.bak "
            "/etc/nginx/snippets/bank-demo-api.conf; else rm -f "
            "/etc/nginx/snippets/bank-demo-api.conf; fi",
            deploy,
        )

    def test_observability_actuator_probes_use_management_port(self) -> None:
        probe_files = (
            "observability/scripts/start-observability-stack.ps1",
            "scripts/run-full-ui-e2e.ps1",
            "scripts/deploy/restart-all.sh",
            "scripts/deploy/obs-jar-swap.sh",
        )
        for relative in probe_files:
            text = self.read(relative)
            self.assertNotIn("127.0.0.1:9090/actuator/", text, relative)
            self.assertNotIn("localhost:9090/actuator/", text, relative)
            self.assertIn("127.0.0.1:9092/actuator/", text, relative)

        start = self.read("observability/scripts/start-observability-stack.ps1")
        self.assertIn("127.0.0.1:8080/actuator/health", start)
        e2e = self.read("scripts/run-full-ui-e2e.ps1")
        self.assertIn("127.0.0.1:8080/actuator/health", e2e)


if __name__ == "__main__":
    unittest.main()
