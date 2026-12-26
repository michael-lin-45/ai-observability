"""Check the application DSL and compose against the actual exporter."""
import json
import re

import yaml

import os
import sys
import unittest
from pathlib import Path

PLATFORM = Path(os.environ["SPL_PLATFORM"])
APP = Path(os.environ["SPL_APP"])
sys.path.insert(0, str(PLATFORM / "adapters/dify-db-exporter"))

from dify_obs_exporter.config import DIFY_SERVER_FLAG_EXPECTED, REQUIRES_DIFY
from dify_obs_exporter.topology import to_graph_definition

COMPOSE = APP / "demo/credit-mall-dify/docker-compose.dify.yml"


def _compose_text() -> str:
    return COMPOSE.read_text(encoding="utf-8")


def _image_tags(text: str) -> list[str]:
    return re.findall(r"^\s*image:\s*(\S+)\s*$", text, re.M)


class JointDifyTest(unittest.TestCase):
    def test_image_compatible_with_exporter(self):
        self.assertEqual(REQUIRES_DIFY, ">=1.17,<1.18")
        tags = [t for t in _image_tags(_compose_text()) if t.startswith("langgenius/dify-")]
        self.assertTrue(tags)
        for tag in tags:
            self.assertEqual(tag.rsplit(":", 1)[-1], "1.17.1")

    def test_the_expected_flags_match_what_the_compose_sets(self):
        """`DIFY_SERVER_FLAG_EXPECTED` 是导出器启动时断言的，必须与部署清单一致。"""
        text = _compose_text()
        for key, expected in DIFY_SERVER_FLAG_EXPECTED.items():
            found = re.findall(r"^\s*%s:\s*['\"]?([^'\"\s]+)['\"]?\s*$" % re.escape(key), text, re.M)
            self.assertTrue(found, f"{key} not set in the compose")
            for value in found:
                self.assertEqual(
                    value, expected,
                    f"{key}={value} in compose but the exporter asserts {expected}",
                )

    def test_credit_mall_chatflow_becomes_platform_definition(self):
        raw = yaml.safe_load((APP / "demo" / "credit-mall-dify" / "chatflow.yml").read_text(encoding="utf-8"))
        converted = to_graph_definition(raw, "credit-mall-dify")
        definition = converted["definition"]
        labels = {node["id"]: node["label"] for node in definition["nodes"]}
        self.assertEqual(labels["kb"], "检索分期规则")
        branch = next(edge for edge in definition["edges"] if edge.get("from") == "branch" and "cond" in edge)
        self.assertEqual(branch["cond"], {"case_hit": "llm", "case_miss": "tool"})
        encoded = json.dumps(definition, ensure_ascii=False)
        self.assertNotIn("gpt-4o-mini", encoded)
        self.assertNotIn("你是信用卡商城助手", encoded)
        self.assertLessEqual(len(encoded), 8192)

    def test_trusted_acceptance_and_late_vote_preserve_the_answer_cohort(self):
        """Two app-owned presentations and one generated-only answer, no live service."""
        import importlib.util
        import secrets
        import tempfile
        from datetime import datetime, timedelta, timezone
        from uuid import UUID
        from dify_obs_exporter import Binding, Scope
        from dify_obs_exporter.feedback import latest_feedback

        def load(name):
            path = APP / "demo" / "credit-mall-dify" / (name + ".py")
            spec = importlib.util.spec_from_file_location(name, path)
            module = importlib.util.module_from_spec(spec)
            spec.loader.exec_module(module)
            return module

        def uid(n):
            return str(UUID(int=n))

        class SyntheticTransport:
            def chat(self, **kwargs):
                return dict(event="message", answer="RESTRICTED_ANSWER",
                            message_id=uid(100 + index), conversation_id=uid(200 + index))

        api, journal = load("gateway_stub"), load("acceptance")
        agent = api.Gateway(SyntheticTransport(), api.SessionMap())
        scope = Scope(uid(1), "df-a", uid(2), "dfa", "main", 1, uid(3))
        subject = object()
        witnesses = set()
        with tempfile.TemporaryDirectory() as folder:
            store = journal.Acceptance(
                Path(folder).resolve(), tenant=scope.tenant, system=scope.system,
                app=scope.app, release=scope.release, version=scope.definition_version,
                key=secrets.token_bytes(32), create=True, authorized=lambda d: d[1] == "df-a",
                resolve_actor=lambda d, p: uid(4) if p is subject else None,
                verify_render=lambda *args: args in witnesses)
            for index in range(3):
                result = agent.handle_trusted(store, "RESTRICTED_QUERY", principal=subject,
                                              request_id=uid(10 + index))
                mid = result["message_id"]
                source = dict(tenant_id=scope.tenant, app_id=scope.app, system=scope.system,
                              workflow_id=scope.release, version=scope.definition_version,
                              id=mid, conversation_id=result["conversation_id"],
                              workflow_run_id=uid(300 + index), status="normal", run_status="succeeded")
                binding = Binding(scope, **store.reconcile(source), model="model-a")
                self.assertEqual(binding.request_id, uid(10 + index))
                args = (result["request_id"], result["biz_session_id"], mid, object())
                with self.assertRaises(journal.Refused):
                    store.presented(None, *args)
                if index < 2:
                    witnesses.add((store.domain, subject, *args))
                    self.assertTrue(store.presented(subject, *args))
                    self.assertFalse(store.presented(subject, *args))
            self.assertEqual(store.visible(), {uid(100): uid(200), uid(101): uid(201)})
            start = datetime.now(timezone.utc)
            later = start + timedelta(days=3)
            vote = dict(id=uid(400), message_id=uid(100), conversation_id=uid(200),
                        version=start, rating="like", subject_match=True)
            rows = [dict(vote, version=later, rating="dislike"), vote, vote,
                    dict(vote, id=uid(401), message_id=uid(102), conversation_id=uid(202))]
            versions = {uid(400): later, uid(401): start}
            summary = latest_feedback(rows, presented=store.visible(), expected_versions=versions)
            self.assertEqual((summary["up"], summary["down"], summary["coverage"]), (0, 1, .5))
            self.assertNotIn("coverage", latest_feedback(rows, expected_versions=versions))
            self.assertNotIn(b"RESTRICTED_", store.path.read_bytes())

    def test_terminal_and_vote_must_match_native_owner_before_signal_intent(self):
        """Use the D1 four-table fixture, exact scoped SQL and both real private journals."""
        import secrets
        import tempfile
        import time
        from datetime import datetime, timezone, timedelta
        from unittest.mock import patch
        from dify_obs_exporter import Binding, Delivery, Closed
        from dify_obs_exporter.pg_reader import terminal, verify_feedback
        from dify_obs_exporter.puller import db_instant

        tests = PLATFORM / "adapters/dify-db-exporter/tests"
        with patch.object(sys, "path", [str(tests), str(APP / "demo/credit-mall-dify"), *sys.path]):
            from test_reliable_source import Replica, SCOPE, key, NOW, END
            from acceptance import Acceptance
            from gateway_stub import Gateway, SessionMap
            from signal_outbox import SignalOutbox, SignalError

        class Reply:
            def chat(self, **kwargs):
                return dict(event="message", message_id=key(1), conversation_id=key(1000),
                            answer="PRIVATE_ANSWER")

        replica = Replica()
        self.addCleanup(replica.db.close)
        replica.messages([1])
        actor, native = key(900), key(700)
        proof = key(123)
        principal = object()
        def source(domain, row):
            return verify_feedback(replica, SCOPE, domain, row, trust_updated=True,
                resolve_end_user=lambda d, who: native if who == actor else None)

        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp).resolve()
            box = SignalOutbox(SCOPE.producer, verify_feedback=source, enabled=True)
            store = Acceptance(path, tenant=SCOPE.tenant, system=SCOPE.system, app=SCOPE.app,
                release=SCOPE.release, version=SCOPE.definition_version, key=secrets.token_bytes(32),
                resolve_actor=lambda d, who: actor if who is principal else None,
                verify_render=lambda *args: args[-1] == proof, authorized=lambda d: d[1] == SCOPE.system,
                create=True, signals=box)
            issued = Gateway(Reply(), SessionMap()).handle_trusted(
                store, "PRIVATE_QUERY", principal=principal, request_id=key(101))
            completed = time.time_ns() // 1000
            epoch = datetime(1970, 1, 1, tzinfo=timezone.utc)
            def stamp(v):
                return db_instant(epoch + timedelta(microseconds=v))
            replica.db.execute("UPDATE public.workflow_runs SET finished_at=?", (stamp(completed),))
            with self.assertRaisesRegex(Closed, "SOURCE_UNVERIFIED"):
                terminal(replica, SCOPE, key(1), actor, completed)
            self.assertEqual(box.snapshot("session")["scan"], 0)
            def lookup(scope, mid):
                row = terminal(replica, scope, mid, native, completed)
                return Binding(scope, **store.reconcile(row), model="model-a")
            queue = Delivery(path, SCOPE, lease=1, authorized=lambda: True, models=("model-a",), create=True)
            for lane, added in (("live", 2), ("history", 0)):
                page = queue.scan(replica, "messages", NOW, END, lane=lane, lookup=lookup)
                self.assertEqual(page["added"], added)
            self.assertEqual(box.snapshot("session")["scan"], 1)
            self.assertTrue(store.presented(principal, key(101), issued["biz_session_id"], key(1), proof))
            vote_us = time.time_ns() // 1000
            replica.insert("message_feedbacks", id=key(600), message_id=key(1),
                conversation_id=key(1000), rating="like", from_end_user_id=native,
                created_at=stamp(vote_us), updated_at=stamp(vote_us))
            vote = dict(id=key(600), message_id=key(1), conversation_id=key(1000),
                        actor_id=actor, rating="like", version=vote_us, occurred_us=vote_us)
            for tampered in (dict(vote, actor_id=native), dict(vote, rating="dislike"),
                             dict(vote, version=vote_us+1)):
                with self.assertRaisesRegex(SignalError, "FEEDBACK_SOURCE"):
                    box.feedback(tampered)
            self.assertEqual(box.snapshot("feedback")["scan"], 0)
            self.assertTrue(box.feedback(vote))
            self.assertFalse(box.feedback(vote))
            for signal in ("session", "presented", "feedback"):
                snap = box.snapshot(signal)
                self.assertEqual((snap["scan"], snap["confirmed"]), (1, 0))
                self.assertNotIn(native, str(snap))
            for file in (queue.path, store.path):
                self.assertNotIn(b"PRIVATE_", file.read_bytes())
                self.assertNotIn(native.encode(), file.read_bytes())
