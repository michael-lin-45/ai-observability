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


class HostReviewTest(unittest.TestCase):
    """APP-TC-035. Synthetic independent review, actual host journal and paged SQL."""

    def setUp(self):
        import secrets
        import tempfile
        from unittest.mock import patch
        from dify_obs_exporter import Delivery
        from dify_obs_exporter.pg_reader import verify_feedback
        from dify_obs_exporter.puller import db_instant

        tests = PLATFORM / "adapters/dify-db-exporter/tests"
        with patch.object(sys, "path", [str(tests), str(APP / "demo/credit-mall-dify"), *sys.path]):
            from test_reliable_source import Replica, SCOPE, key, NOW, END, NS
            from acceptance import Acceptance, Refused
            from gateway_stub import Gateway, SessionMap
            from signal_outbox import SignalOutbox

        class Reply:
            def chat(self, **kwargs):
                return dict(event="message", message_id=key(1), conversation_id=key(1000),
                            answer="PRIVATE_ANSWER")

        self.refused, self.key, self.start, self.end = Refused, key, NOW, END
        self.allowed = True
        self.replica = Replica()
        self.addCleanup(self.replica.db.close)
        self.replica.messages([1])
        self.replica.db.execute("UPDATE public.workflow_runs SET finished_at=?", (db_instant(NOW),))
        path = Path(self.enterContext(tempfile.TemporaryDirectory())).resolve()
        self.delivery = Delivery(path, SCOPE, lease=1, authorized=lambda: True,
                                 models=("model-a",), create=True)
        self.box = SignalOutbox(SCOPE.producer, enabled=True, verify_feedback=lambda d, row:
            verify_feedback(self.replica, SCOPE, d, row, trust_updated=True,
                            resolve_end_user=lambda domain, actor: key(700) if actor == key(900) else None))
        principal = object()
        self.host = Acceptance(path, tenant=SCOPE.tenant, system=SCOPE.system, app=SCOPE.app,
            release=SCOPE.release, version=SCOPE.definition_version, key=secrets.token_bytes(32),
            resolve_actor=lambda d, who: key(900) if who is principal else None,
            verify_render=lambda *args: args[-1] == key(123), authorized=lambda d: self.allowed,
            create=True, signals=self.box)
        with patch("acceptance.time.time_ns", return_value=NS):
            answer = Gateway(Reply(), SessionMap()).handle_trusted(
                self.host, "PRIVATE_QUERY", principal=principal, request_id=key(101))
            self.host.reconcile(dict(tenant_id=SCOPE.tenant, system=SCOPE.system, app_id=SCOPE.app,
                workflow_id=SCOPE.release, version=SCOPE.definition_version, status="normal",
                run_status="succeeded", workflow_run_id=key(400), id=key(1),
                conversation_id=key(1000), completed_us=NS // 1000))
            self.host.presented(principal, key(101), answer["biz_session_id"], key(1), key(123))
        self.review = dict(scope=SCOPE, start=NOW, end=END, watermark=END, complete=True,
                           trust_updated=True, presented={key(1): key(1000)}, versions={})

    def read(self, review, watermark=None):
        return self.host._feedback_snapshot(self.delivery, self.replica, self.start, self.end,
            current_watermark=watermark if watermark is not None else lambda *args: self.end,
            read_review=lambda *args: review)

    def state(self):
        return self.delivery.snapshot(), self.box.snapshot("feedback"), self.host.path.read_bytes()

    def waiting(self, result):
        self.assertEqual(result["status"], "WAITING_SOURCE")
        self.assertTrue(result.keys().isdisjoint({"up", "down", "coverage", "rated", "points"}))

    def test_complete_empty_then_verified_vote(self):
        from dify_obs_exporter.puller import db_instant
        from types import MappingProxyType
        result = self.read(dict(self.review, versions=MappingProxyType({})))
        self.assertEqual((result["status"], result["presented"], result["rated"], result["coverage"]),
                         ("OK", 1, 0, 0.0))
        key = self.key
        self.replica.insert("message_feedbacks", id=key(600), message_id=key(1),
            conversation_id=key(1000), rating="like", from_end_user_id=key(700),
            updated_at=db_instant(self.end))
        self.waiting(self.read(self.review))
        result = self.read(dict(self.review, versions={key(600): self.end}))
        self.assertEqual((result["status"], result["rated"], result["coverage"]), ("OK", 1, 1.0))
        stamp = int(self.end.timestamp()) * 1000000
        self.assertTrue(self.box.feedback(dict(id=key(600), message_id=key(1), conversation_id=key(1000),
            actor_id=key(900), rating="like", version=stamp, occurred_us=stamp)))
        saved = self.state()
        self.waiting(self.read(dict(self.review, complete=False)))
        self.waiting(self.read(None))
        self.assertEqual(self.state(), saved)

    def test_missing_or_unbound_review_never_becomes_empty(self):
        from dataclasses import replace
        from unittest.mock import patch
        scope = self.delivery.scope
        saved = self.state()
        with patch.object(self.delivery, "feedback_snapshot") as snapshot:
            for label, change in (
                ("absent", None), ("partial", dict(complete=False)), ("flag", dict(complete=1)),
                ("unknown", dict(versions=None)), ("list", dict(versions=[])),
                ("stale", dict(watermark=self.start)), ("other start", dict(start=self.end)),
                ("other end", dict(end=self.start)), ("untrusted clock", dict(trust_updated=False)),
                ("other app", dict(scope=replace(scope, app=self.key(99)))),
                ("other release", dict(scope=replace(scope, release=self.key(99)))),
                ("other version", dict(scope=replace(scope, definition_version="2"))),
                ("wrong parent", dict(presented={self.key(1): self.key(99)}))):
                with self.subTest(label):
                    self.waiting(self.read(None if change is None else dict(self.review, **change)))
            self.waiting(self.read(self.review, lambda *args: None))
            self.waiting(self.read(dict(self.review, watermark=self.start), lambda *args: self.start))
            snapshot.assert_not_called()
        self.assertEqual(self.state(), saved)

    def test_wrong_delivery_domain_stops_before_source_access(self):
        from dataclasses import replace
        from unittest.mock import Mock, patch
        wrong = replace(self.delivery.scope, app=self.key(88))
        watermark = Mock(return_value=self.end)
        with patch.object(self.delivery, "scope", wrong):
            with self.assertRaisesRegex(self.refused, "FEEDBACK_DOMAIN"):
                self.read(self.review, watermark)
        watermark.assert_not_called()

    def test_expiry_or_revocation_during_read_discards_zero(self):
        from unittest.mock import Mock, patch
        saved = self.state()
        self.waiting(self.read(self.review, Mock(side_effect=[self.end, None])))
        with patch.object(self.host, "visible", side_effect=[self.review["presented"], {}]):
            self.waiting(self.read(self.review))

        def revoke(*args):
            self.allowed = False
            return []

        with patch.object(self.replica, "read_page", side_effect=revoke):
            with self.assertRaisesRegex(self.refused, "DOMAIN_REVOKED"):
                self.read(self.review)
        self.allowed = True
        self.assertEqual(self.state(), saved)

    def test_interrupted_read_and_degraded_clock_never_return_zero(self):
        from unittest.mock import Mock, patch
        from dify_obs_exporter import Closed
        from dify_obs_exporter.puller import db_instant
        saved = self.state()
        with self.assertRaisesRegex(OSError, "REVIEW_INTERRUPTED"):
            self.host._feedback_snapshot(self.delivery, self.replica, self.start, self.end,
                current_watermark=lambda *args: self.end,
                read_review=Mock(side_effect=OSError("REVIEW_INTERRUPTED")))
        with patch.object(self.replica, "read_page", return_value={}):
            with self.assertRaisesRegex(Closed, "SOURCE_READ_FAILED"):
                self.read(self.review)
        fields = self.replica.actual["message_feedbacks"]
        fields.remove("updated_at")
        self.waiting(self.read(self.review))
        fields.add("updated_at")
        key = self.key
        self.replica.insert("message_feedbacks", id=key(600), message_id=key(1),
            conversation_id=key(1000), rating="like", from_end_user_id=key(999),
            updated_at=db_instant(self.start))
        page = self.replica.read_page
        def interrupted(*args):
            if args[-2] is not None:
                raise OSError("PAGE_INTERRUPTED")
            return page(*args)
        with patch.object(self.replica, "read_page", side_effect=interrupted):
            with self.assertRaisesRegex(OSError, "PAGE_INTERRUPTED"):
                self.read(self.review)
        self.assertEqual(self.state(), saved)

    def audit_connection(self):
        from contextlib import nullcontext
        from types import SimpleNamespace
        from unittest.mock import Mock
        # SQLite runs the two real SELECTs. The PG driver boundary is an explicit stub.
        conn = SimpleNamespace(autocommit=True, info=SimpleNamespace(
            transaction_status=SimpleNamespace(name="IDLE")), cursor=self.replica.cursor,
            transaction=Mock(return_value=nullcontext()), execute=Mock())
        self.replica._conn = conn
        return conn

    def audit(self, start=None):
        from dify_obs_exporter.feedback_audit import _audit_feedback
        return _audit_feedback(self.delivery, self.replica, self.host, start or self.start,
                               self.end, page_size=1)

    def insert_vote(self, actor=700, origin="user", index=600):
        from dify_obs_exporter.puller import db_instant
        key = self.key
        self.replica.insert("message_feedbacks", id=key(index), message_id=key(1),
            conversation_id=key(1000), rating="like", from_source=origin,
            from_end_user_id=key(actor), updated_at=db_instant(self.start))

    def test_manifest_matching_snapshot_never_certifies_a_window(self):
        from unittest.mock import patch
        conn = self.audit_connection()
        saved = self.state()
        with patch.object(self.delivery, "feedback_snapshot", wraps=self.delivery.feedback_snapshot) as read:
            self.assertEqual(self.audit(), dict(status="WAITING_SOURCE", comparison="MATCH"))
            self.assertIsNone(read.call_args.kwargs["expected_versions"])
        conn.transaction.assert_called_once_with(force_rollback=True)
        conn.execute.assert_called_once_with("SET TRANSACTION ISOLATION LEVEL REPEATABLE READ, READ ONLY")
        self.insert_vote(origin="admin", index=601)
        self.assertEqual(self.audit(), dict(status="WAITING_SOURCE", comparison="MATCH"))
        self.insert_vote()
        self.assertEqual(self.audit(), dict(status="WAITING_SOURCE", comparison="MATCH"))
        self.assertEqual(self.state(), saved)

    def test_manifest_detects_omissions_and_same_version_disagreement(self):
        from unittest.mock import patch
        self.audit_connection()
        self.insert_vote()
        saved = self.state()
        mismatch = dict(status="WAITING_SOURCE", comparison="MISMATCH")
        # A current vote outside the narrow scan is still in the independent answer lookup.
        self.assertEqual(self.audit(start=self.end), mismatch)
        with patch.object(self.replica, "read_page", return_value=[]):
            self.assertEqual(self.audit(), mismatch)
        page = self.replica.read_page
        def wrong_vote(*args):
            return [dict(r, rating="dislike") for r in page(*args)]
        with patch.object(self.replica, "read_page", side_effect=wrong_vote):
            self.assertEqual(self.audit(), mismatch)
        self.assertEqual(self.state(), saved)

    def test_manifest_requires_verified_owner_and_exact_current_answer(self):
        from dify_obs_exporter import Closed
        self.audit_connection()
        saved = self.state()
        self.insert_vote(actor=999)
        with self.assertRaisesRegex(Closed, "FEEDBACK_REVIEW_OWNER"):
            self.audit()
        self.insert_vote(index=602)
        with self.assertRaisesRegex(Closed, "FEEDBACK_REVIEW_SET"):
            self.audit()
        self.replica.db.execute("UPDATE public.workflow_runs SET finished_at=NULL")
        with self.assertRaisesRegex(Closed, "FEEDBACK_REVIEW_SET"):
            self.audit()
        self.assertEqual(self.state(), saved)

    def test_manifest_fails_closed_on_partial_review_and_stale_lease(self):
        from unittest.mock import patch
        from dify_obs_exporter import Closed
        conn = self.audit_connection()
        saved = self.state()
        cursor = self.replica.cursor
        def broken():
            c = cursor()
            original = c.fetchall
            def fetchall():
                if "m.id IN (" in self.replica.calls[-1][0]:
                    raise OSError("private detail")
                return original()
            c.fetchall = fetchall
            return c
        with patch.object(conn, "cursor", side_effect=broken):
            with self.assertRaisesRegex(Closed, "^FEEDBACK_REVIEW_READ$"):
                self.audit()
        self.assertEqual(self.state(), saved)
        conn.info.transaction_status.name = "INTRANS"
        with self.assertRaisesRegex(Closed, "FEEDBACK_REVIEW_CONNECTION"):
            self.audit()
        conn.info.transaction_status.name = "IDLE"
        self.delivery.handover(2)
        with self.assertRaisesRegex(Closed, "LEASE_REVOKED"):
            self.audit()

    def test_manifest_rechecks_authorization_and_visible_set(self):
        from unittest.mock import patch
        from dify_obs_exporter import Closed
        self.audit_connection()
        saved = self.state()
        with patch.object(self.host, "visible", side_effect=[self.review["presented"], {}]):
            with self.assertRaisesRegex(Closed, "FEEDBACK_REVIEW_CHANGED"):
                self.audit()
        page = self.replica.read_page
        def revoke(*args):
            self.allowed = False
            return page(*args)
        with patch.object(self.replica, "read_page", side_effect=revoke):
            with self.assertRaisesRegex(self.refused, "DOMAIN_REVOKED"):
                self.audit()
        self.allowed = True
        self.assertEqual(self.state(), saved)

    def test_manifest_two_empty_reads_do_not_retract_a_known_vote(self):
        from dify_obs_exporter.puller import db_instant
        self.audit_connection()
        self.insert_vote()
        key = self.key
        stamp = int(self.start.timestamp()) * 1000000
        self.assertTrue(self.box.feedback(dict(id=key(600), message_id=key(1),
            conversation_id=key(1000), actor_id=key(900), rating="like",
            version=stamp, occurred_us=stamp)))
        saved = self.state()
        # A second fixture lacks the vote. Both queries now agree, but neither
        # can explain whether the source is delayed or a withdrawal occurred.
        self.replica = type(self.replica)()
        self.addCleanup(self.replica.db.close)
        self.replica.messages([1])
        self.replica.db.execute("UPDATE public.workflow_runs SET finished_at=?", (db_instant(self.start),))
        self.audit_connection()
        self.assertEqual(self.audit(), dict(status="WAITING_SOURCE", comparison="MATCH"))
        self.assertEqual(self.state(), saved)
