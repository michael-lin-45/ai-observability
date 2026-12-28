"""Developer checks for APP-TC-032/034/037/038. SQLite is not a PG acceptance run."""
from dataclasses import replace
from hashlib import sha256
import json
from datetime import datetime, timedelta, timezone
from pathlib import Path
import sqlite3
import sys
import tempfile
import unittest
from unittest.mock import patch
from uuid import UUID

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
sys.path.insert(0, str(HERE.parent))
from dify_obs_exporter.puller import PgGateway, db_instant
from dify_obs_exporter.reliable import Closed, Delivery, Point, Scope
from dify_obs_exporter.source import Binding, FEEDBACK, FIELDS, MESSAGES, NODES, RUNS, UsageReceipt
from test_d1_schema_frozen import D1_ACTUAL

NOW = datetime(2026, 12, 26, 12, 0, tzinfo=timezone.utc)
END = NOW + timedelta(seconds=1)
NS = int(NOW.timestamp()) * 10**9
MARKER = "PRIVATE_RAW_DIFY_SENTINEL"


def key(index):
    return str(UUID(int=index))


SCOPE = Scope(key(301), "df-a", key(302), "dfa", "main", 1, key(303))


def point(index, **kwargs):
    return replace(Point(key(index), key(index+100), "input", index, "model-a", NS-1, NS), **kwargs)


def raw_for(mid):
    i = UUID(mid).int
    return json.dumps(dict(prompt_tokens=i, completion_tokens=i+1)).encode()


def accept(scope, mid, raw=None):
    i = UUID(mid).int
    return Binding(scope, key(i + 100), key(1000), mid, key(400), NS, "model-a",
                   call_id=key(i+2000), attempt_id=key(i+3000),
                   usage_sha256=sha256(raw_for(mid) if raw is None else raw).hexdigest())


def receipt(scope, mid, version):
    return UsageReceipt(accept(scope, mid), "pre_plugin", raw_for(mid))


class Cursor:
    """Exercise the production SQL with public schema and driver placeholders adapted."""
    def __init__(self, conn):
        self.owner = conn
        self.cur = conn.db.cursor()

    def __enter__(self):
        return self

    def __exit__(self, *args):
        self.cur.close()

    def execute(self, sql, args):
        self.owner.calls.append((sql, args))
        self.cur.execute(sql.replace("%s", "?"), args)
        self.description = self.cur.description

    def fetchall(self):
        return self.cur.fetchall()


class Replica(PgGateway):
    def __init__(self):
        super().__init__(self)
        self.calls = []
        self.db = sqlite3.connect(":memory:")
        self.db.execute("ATTACH ':memory:' AS public")
        self.actual = {table: set(cols) for table, cols in D1_ACTUAL.items()}
        for table, cols in self.actual.items():
            fields = ",".join(f'"{col}"' for col in cols)
            self.db.execute(f'CREATE TABLE public."{table}" ({fields})')
        self.insert(RUNS, id=key(400), tenant_id=SCOPE.tenant, workflow_id=SCOPE.release,
                    version=SCOPE.definition_version, status="succeeded", graph=MARKER)

    def _verify_reader(self):
        # The in-memory SQL fixture has no PostgreSQL roles. Test their guard separately.
        pass

    def cursor(self):
        return Cursor(self)

    def column_map(self, tables):
        return self.actual

    def insert(self, table, **values):
        data = dict(app_id=SCOPE.app, created_at=db_instant(NOW))
        if table in (MESSAGES, FEEDBACK):
            data["from_source"] = "api" if table == MESSAGES else "user"
        data.update(values)
        columns = ",".join(data)
        args = ",".join("?" for _ in data)
        self.db.execute(f"INSERT INTO public.{table} ({columns}) VALUES ({args})", tuple(data.values()))

    def messages(self, indices):
        for i in indices:
            self.insert(MESSAGES, id=key(i), conversation_id=key(1000),
                        workflow_run_id=key(400), status="normal", query=MARKER, answer=MARKER,
                        from_end_user_id=key(700),
                        message_tokens=i, answer_tokens=i+1, updated_at=db_instant(NOW))


class SourceTest(unittest.TestCase):
    def setUp(self):
        root = tempfile.TemporaryDirectory()
        self.addCleanup(root.cleanup)
        self.directory = Path(root.name).resolve()
        self.replica = Replica()
        self.addCleanup(self.replica.db.close)
        self.approved = True
        self.queue = self.open(create=True)

    def open(self, scope=SCOPE, lease=1, create=False, usage_lookup=receipt):
        return Delivery(self.directory, scope, lease=lease, models=("model-a",), capacity=20,
                        authorized=lambda: self.approved, create=create, usage_lookup=usage_lookup)

    def page(self, table=MESSAGES, **kwargs):
        options = dict(page_size=3, directions=("input",), trust_updated=True, lookup=accept)
        options.update(kwargs)
        return self.queue.scan(self.replica, table, NOW, END, **options)

    def drain(self, **kwargs):
        pages = []
        for _ in range(20):
            page = self.page(**kwargs)
            pages.append((page["rows"], page["added"]))
            if page["done"] or page["full"]:
                return pages
        self.fail("unbounded scan")

    def test_same_second_late_insert_and_overlapping_history(self):
        self.replica.messages(range(2, 9))
        self.assertEqual(self.drain(), [(3, 3), (3, 3), (1, 1), (0, 0)])
        self.replica.messages([1])
        self.assertEqual(self.drain(), [(3, 1), (3, 0), (2, 0), (0, 0)])
        live = self.queue.snapshot()["cursors"][0]
        self.assertEqual(self.drain(lane="history"), [(3, 0), (3, 0), (2, 0), (0, 0)])
        state = self.open().snapshot()
        self.assertIn(live, state["cursors"])
        self.assertEqual(len(state["positions"]), 8)
        self.assertEqual(state["confirmed"], 0)
        self.assertNotIn(MARKER.encode(), self.queue.path.read_bytes())
        for sql, args in self.replica.calls:
            for name in ('"query"', '"answer"', '"inputs"', '"outputs"', '"graph"', '"error"'):
                self.assertNotIn(name, sql)
            self.assertIn("ORDER BY", sql)
            self.assertIn(SCOPE.app, args)
            self.assertIn(SCOPE.tenant, args)

    def test_resume_after_page_two_has_fixed_upper_bound(self):
        self.replica.messages(range(1, 9))
        self.page()
        self.page()
        self.queue = self.open()
        page = self.queue.scan(self.replica, MESSAGES, NOW, END + timedelta(hours=2),
                               page_size=3, directions=("input",), trust_updated=True, lookup=accept)
        self.assertEqual((page["added"], page["upper"]), (2, db_instant(END)))
        self.assertTrue(self.page()["done"])
        self.assertEqual(len(self.queue.snapshot()["positions"]), 8)

    def test_direction_change_cannot_skip_the_first_page_on_restart(self):
        self.replica.messages([1, 2])
        self.page(page_size=1)
        before = self.queue.snapshot()
        self.queue = self.open()
        with self.assertRaisesRegex(Closed, "DIRECTION_CHANGED"):
            self.page(directions=("output",))
        self.assertEqual(before, self.queue.snapshot())

    def test_zero_proof_must_be_explicit_per_direction(self):
        self.replica.messages([1])
        self.replica.db.execute("UPDATE public.messages SET message_tokens=0")
        with self.assertRaisesRegex(Closed, "ZERO_EVIDENCE"):
            self.page(lookup=lambda s, m: replace(accept(s, m), measured_zero="not-input"))
        self.assertEqual(self.queue.snapshot()["positions"], [])

    def test_full_stops_before_select_and_leaves_five_at_source(self):
        self.replica.messages(range(1, 26))
        pages = self.drain(page_size=50)
        self.assertEqual(pages, [(20, 20), (0, 0)])
        self.assertEqual(len(self.replica.calls), 1)
        self.assertEqual(self.queue.snapshot()["cursors"][0]["row_id"], key(20))

    def test_readonly_disk_rolls_back_cursor_and_queue(self):
        self.replica.messages([1])
        real = sqlite3.connect

        def readonly(*args, **kwargs):
            db = real(*args, **kwargs)
            db.execute("PRAGMA query_only=ON")
            return db

        with patch("sqlite3.connect", side_effect=readonly), self.assertRaises(sqlite3.OperationalError):
            self.page()
        self.assertEqual(self.queue.snapshot()["positions"], [])
        self.assertEqual(self.queue.snapshot()["cursors"], [])

    def test_missing_point_quarantined_and_no_raw_rows_or_unknown_status(self):
        self.replica.messages([1, 2, 3])
        self.replica.db.execute("UPDATE public.messages SET message_tokens=NULL WHERE id=?", (key(3),))
        self.replica.db.execute("UPDATE public.messages SET status=NULL WHERE id=?", (key(2),))
        with self.assertRaisesRegex(Closed, "TERMINAL_UNVERIFIED"):
            self.page()
        self.assertEqual(self.queue.snapshot()["positions"], [])
        self.replica.db.execute("UPDATE public.messages SET status='normal'")
        self.page()
        positions = self.queue.snapshot()["positions"]
        self.assertEqual([p["state"] for p in positions], ["READY", "READY", "QUARANTINED"])
        self.assertNotIn(MARKER.encode(), self.queue.path.read_bytes())

    def test_critical_columns_close_only_dependent_streams(self):
        for table, fields in FIELDS.items():
            for field in fields:
                with self.subTest(table=table, field=field):
                    self.replica.actual[table].remove(field)
                    with self.assertRaisesRegex(Closed, "MISSING_COLUMNS"):
                        self.page(table)
                    self.replica.actual[table].add(field)
        self.replica.actual[NODES].remove("node_execution_id")
        self.replica.actual[MESSAGES].remove("provider_response_latency")
        self.replica.actual[MESSAGES].remove("updated_at")
        page = self.page()
        self.assertTrue(page["rescan_required"])
        self.assertIn("provider_response_latency", page["degraded"])
        self.assertEqual(self.page(RUNS)["rows"], 1)

    def test_run_node_feedback_and_old_edit(self):
        self.replica.messages([1])
        self.replica.insert(NODES, id=key(500), tenant_id=SCOPE.tenant, workflow_id=SCOPE.release,
                            workflow_run_id=key(400), node_execution_id=key(501),
                            node_id="node", node_type="tool", status="succeeded", outputs=MARKER)
        self.replica.insert(FEEDBACK, id=key(600), message_id=key(1), conversation_id=key(1000),
                            rating="like", updated_at=db_instant(NOW), content=MARKER,
                            from_end_user_id=key(700))
        for table in (NODES, RUNS):
            self.assertEqual(self.page(table)["rows"], 1)
        self.assertEqual(self.page(FEEDBACK)["feedback"][0]["rating"], "like")
        self.assertTrue(self.page(FEEDBACK)["done"])
        future = NOW + timedelta(days=3)
        self.replica.db.execute("UPDATE public.message_feedbacks SET rating='dislike', updated_at=?",
                                (db_instant(future),))
        page = self.queue.scan(self.replica, FEEDBACK, END, future, trust_updated=True)
        self.assertEqual(page["feedback"][0]["rating"], "dislike")
        self.assertEqual(len(self.queue.snapshot()["cursors"]), 3)
        self.assertEqual(self.queue.snapshot()["positions"], [])
        self.assertNotIn(MARKER.encode(), self.queue.path.read_bytes())

    def test_cross_app_domain_or_wrong_release_never_enqueued(self):
        self.replica.messages([1])
        for change in (dict(app=key(304)), dict(tenant=key(305)), dict(definition_version="2")):
            other = replace(SCOPE, **change)
            self.assertEqual(self.replica.read_page(other, MESSAGES, "updated_at",
                             db_instant(NOW), db_instant(END), None, 3), [])
            with self.assertRaisesRegex(Closed, "STATE_SCOPE"):
                self.open(scope=other)
            with self.assertRaisesRegex(Closed, "ACCEPTANCE_BINDING"):
                self.page(lookup=lambda scope, mid: accept(other, mid))
        self.assertEqual(self.queue.snapshot()["positions"], [])

    def test_lease_and_revocation_close_old_handles(self):
        old = self.open()
        self.queue.handover(2)
        with self.assertRaisesRegex(Closed, "LEASE_REVOKED"):
            old.enqueue([point(1)])
        new = self.open(lease=2)
        self.approved = False
        with self.assertRaisesRegex(Closed, "AUTH_DENIED"):
            new.enqueue([point(1)])
        self.approved = True
        new.revoke()
        with self.assertRaisesRegex(Closed, "LEASE_REVOKED"):
            self.open(lease=2)

    def test_content_conflict_and_untrusted_fields_do_not_write(self):
        self.directory = self.directory / "manual"
        self.directory.mkdir()
        self.queue = self.open(create=True, usage_lookup=None)
        self.assertEqual(self.queue.enqueue([point(1), point(1)]), 1)
        for change in (dict(value=2), dict(version=2), dict(request_id=MARKER),
                       dict(value=MARKER), dict(model=MARKER)):
            with self.assertRaises(Closed):
                self.queue.enqueue([point(2), point(1, **change)])
        self.assertEqual(len(self.queue.snapshot()["positions"]), 1)
        self.assertNotIn(MARKER.encode(), self.queue.path.read_bytes())

    def test_default_zero_is_missing_and_measured_zero_requires_evidence(self):
        self.replica.messages([1])
        self.replica.db.execute("UPDATE public.messages SET message_tokens=0, answer_tokens=0")
        raw = b'{"completion_tokens":0}'
        bound = replace(accept(SCOPE, key(1), raw), measured_zero=("output",))
        self.queue = self.open(usage_lookup=lambda *args: UsageReceipt(bound, "pre_plugin", raw))
        self.page(directions=("input", "output"), lookup=lambda *args: bound)
        self.assertEqual([row["state"] for row in self.queue.snapshot()["positions"]],
                         ["QUARANTINED", "READY"])
        replace(SCOPE, definition_version="2026-12-26 21:31:00.123456").validate()
        with self.assertRaisesRegex(Closed, "FRESH_WRITER_REQUIRED"):
            replace(SCOPE, source_epoch=2).validate()

    def test_feedback_complete_empty_manifest_preserves_zero(self):
        self.replica.messages([1, 2])
        # The independent reviewer attests that this exact window has no votes.
        result = self.queue.feedback_snapshot(
            self.replica, NOW, END, presented={key(1): key(1000), key(2): key(1000)},
            expected_versions={}, trust_updated=True, page_size=1)
        self.assertEqual(result["status"], "OK")
        self.assertEqual((result["presented"], result["rated"], result["coverage"]), (2, 0, 0.0))

    def test_feedback_empty_read_does_not_hide_missing_or_incomplete_evidence(self):
        self.replica.messages([1, 2])
        visible = {key(1): key(1000), key(2): key(1000)}

        def snapshot(manifest):
            return self.queue.feedback_snapshot(self.replica, NOW, END, presented=visible,
                                                expected_versions=manifest, trust_updated=True, page_size=1)

        for manifest in (None, {key(600): NOW}):
            with self.subTest(manifest=manifest):
                result = snapshot(manifest)
                self.assertEqual(result["status"], "WAITING_SOURCE")
                self.assertNotIn("coverage", result)

        # The first page has no eligible vote. Losing the continuation is not EOF.
        self.replica.insert(FEEDBACK, id=key(600), message_id=key(1), conversation_id=key(1000),
                            rating="like", updated_at=db_instant(NOW), from_end_user_id=None)
        read_page = self.replica.read_page

        def interrupted(scope, table, clock, lower, upper, after, limit):
            if after:
                raise Closed("SOURCE_READ_FAILED")
            return read_page(scope, table, clock, lower, upper, after, limit)

        with patch.object(self.replica, "read_page", side_effect=interrupted):
            with self.assertRaisesRegex(Closed, "^SOURCE_READ_FAILED$"):
                snapshot({})
        self.approved = False
        with self.assertRaisesRegex(Closed, "^AUTH_DENIED$"):
            snapshot({})

    def test_full_feedback_snapshot_rechecks_author_and_manifest(self):
        self.replica.messages([1, 2, 3])
        for index, message, user in [(600, 1, key(700)), (601, 3, key(700)),
                                     (602, 2, None), (603, 2, key(701))]:
            self.replica.insert(FEEDBACK, id=key(index), message_id=key(message),
                                conversation_id=key(1000), rating="like", updated_at=db_instant(NOW),
                                content=MARKER, from_end_user_id=user)
        visible = {key(i): key(1000) for i in (1, 2)}
        versions = {key(600): NOW, key(601): NOW}

        def snapshot(**kwargs):
            options = dict(presented=visible, expected_versions=versions, trust_updated=True, page_size=1)
            options.update(kwargs)
            return self.queue.feedback_snapshot(self.replica, NOW, END, **options)

        first = snapshot()
        self.assertEqual((first["up"], first["down"], first["coverage"]), (1, 0, .5))
        self.assertEqual(len(first["details"]), 2)
        self.assertNotIn(key(700), str(first))
        self.assertNotIn(MARKER, str(first))
        for missing in (dict(presented=None), dict(expected_versions=None),
                        dict(trust_updated=False), dict(expected_versions={})):
            self.assertNotIn("coverage", snapshot(**missing))
        self.replica.db.execute("UPDATE public.message_feedbacks SET rating='dislike', "
                                "updated_at=? WHERE id=?", (db_instant(END), key(600)))
        self.assertNotIn("coverage", snapshot())
        versions[key(600)] = END
        final = snapshot()
        self.assertEqual((final["up"], final["down"], final["coverage"]), (0, 1, .5))
        self.assertEqual(self.queue.snapshot()["cursors"], [])
        self.assertEqual(self.queue.snapshot()["positions"], [])

    def test_duplicate_old_rating_replay_and_conflict(self):
        from dify_obs_exporter.feedback import latest_feedback
        row = dict(id=key(600), message_id=key(1), conversation_id=key(1000), rating="like",
                   version=NOW, subject_match=True)
        edited = dict(row, rating="dislike", version=END)
        result = latest_feedback([edited, row, row], presented={key(1): key(1000)},
                                 expected_versions={key(600): END})
        self.assertEqual((result["rated"], result["down"], result["up"]), (1, 1, 0))
        with self.assertRaisesRegex(Closed, "FEEDBACK_VERSION_CONFLICT"):
            latest_feedback([row, dict(row, rating="dislike")])
        with self.assertRaisesRegex(Closed, "FEEDBACK_PARENT_CONFLICT"):
            latest_feedback([row, dict(edited, message_id=key(2))])

    def test_unresolved_parent_does_not_become_an_empty_finished_page(self):
        self.replica.messages([1, 2, 3])
        self.replica.db.execute("UPDATE public.messages SET workflow_run_id=NULL WHERE id=?", (key(2),))
        with self.assertRaisesRegex(Closed, "PARENT_UNVERIFIED"):
            self.page()
        self.assertEqual(self.queue.snapshot()["positions"], [])
        self.assertEqual(self.queue.snapshot()["cursors"], [])
        self.replica.db.execute("UPDATE public.messages SET workflow_run_id=? WHERE id=?", (key(400), key(2)))
        self.assertEqual(self.drain(), [(3, 3), (0, 0)])

    def test_orphan_feedback_stops_before_persisting_cursor(self):
        self.replica.insert(FEEDBACK, id=key(600), message_id=key(1), conversation_id=key(1000),
                            rating="like", updated_at=db_instant(NOW), from_end_user_id=key(700))
        with self.assertRaisesRegex(Closed, "PARENT_UNVERIFIED"):
            self.page(FEEDBACK)
        self.assertEqual(self.queue.snapshot()["cursors"], [])

    def test_same_actor_cannot_promote_admin_vote_or_failed_terminal(self):
        self.replica.messages([1])
        self.replica.insert(FEEDBACK, id=key(600), message_id=key(1), conversation_id=key(1000),
                            rating="like", updated_at=db_instant(NOW), from_end_user_id=key(700))
        for stmt in ("UPDATE public.message_feedbacks SET from_source='admin'",
                     "UPDATE public.messages SET from_source='console'",
                     "UPDATE public.messages SET status='error'",
                     "UPDATE public.workflow_runs SET status='failed'"):
            with self.subTest(stmt=stmt):
                self.replica.db.execute("SAVEPOINT negative")
                try:
                    self.replica.db.execute(stmt)
                    snapshot = self.queue.feedback_snapshot(
                        self.replica, NOW, END, presented={key(1): key(1000)},
                        expected_versions={key(600): NOW}, trust_updated=True)
                    self.assertEqual(snapshot["status"], "WAITING_SOURCE")
                    self.assertNotIn("coverage", snapshot)
                finally:
                    self.replica.db.execute("ROLLBACK TO negative")
                    self.replica.db.execute("RELEASE negative")

    def test_pg_reader_guard_cannot_be_replaced_by_a_count_or_wrong_role(self):
        from unittest.mock import MagicMock
        from dify_obs_exporter.pg_reader import CHECKS, check_reader
        conn = MagicMock()
        cur = conn.cursor.return_value.__enter__.return_value
        cur.fetchone.return_value = (True,) * len(CHECKS)
        check_reader(conn)
        for i, reason in enumerate(CHECKS):
            flags = [True] * len(CHECKS)
            flags[i] = False
            cur.fetchone.return_value = tuple(flags)
            with self.assertRaisesRegex(Closed, reason):
                PgGateway(conn).read_page(SCOPE, MESSAGES, "updated_at", db_instant(NOW), db_instant(END), None, 1)
        for malformed in ((1,), (1,) * len(CHECKS), None):
            cur.fetchone.return_value = malformed
            with self.assertRaises(Closed):
                check_reader(conn)
        cur.execute.side_effect = RuntimeError(MARKER)
        with self.assertRaisesRegex(Closed, "^READER_UNAVAILABLE$"):
            check_reader(conn)
        cur.fetchall.assert_not_called()

    def test_exact_terminal_and_feedback_bridge(self):
        from dify_obs_exporter.pg_reader import terminal, verify_feedback
        self.replica.messages([1])
        self.replica.db.execute("UPDATE public.workflow_runs SET finished_at=?", (db_instant(NOW),))
        src = terminal(self.replica, SCOPE, key(1), key(700), NS // 1000)
        self.assertEqual(src["workflow_run_id"], key(400))
        self.assertNotIn(key(700), str(src))
        self.assertNotIn(MARKER, str(src))
        with self.assertRaisesRegex(Closed, "UNVERIFIED_COMPLETION"):
            terminal(self.replica, SCOPE, key(1), key(700), NS // 1000 - 1)
        for scope, user in [(SCOPE,key(701)), (replace(SCOPE, app=key(900)),key(700)),
                            (replace(SCOPE, definition_version="other"),key(700))]:
            with self.assertRaisesRegex(Closed, "SOURCE_UNVERIFIED"):
                terminal(self.replica, scope, key(1), user, NS // 1000)
        self.replica.insert(FEEDBACK, id=key(600), message_id=key(1), conversation_id=key(1000),
                            rating="like", updated_at=db_instant(NOW), from_end_user_id=key(700))
        domain = (SCOPE.tenant, SCOPE.system, SCOPE.app, SCOPE.release, SCOPE.definition_version)
        row = dict(id=key(600), message_id=key(1), conversation_id=key(1000), actor_id=key(900),
                   rating="like", version=NS // 1000, occurred_us=NS // 1000)
        def verify(data, trusted=True):
            return verify_feedback(self.replica, SCOPE, domain, data,
                resolve_end_user=lambda d, a: key(700) if d == domain and a == key(900) else None,
                trust_updated=trusted)
        self.assertTrue(verify(row))
        with self.assertRaisesRegex(Closed, "FEEDBACK_CLOCK"):
            verify(row, False)
        with self.assertRaisesRegex(Closed, "END_USER_UNVERIFIED"):
            verify(dict(row, actor_id=key(700)))
        self.assertFalse(verify(dict(row, rating="dislike")))
        self.assertFalse(verify(dict(row, occurred_us=row["occurred_us"] + 1)))
        self.replica.db.execute("UPDATE public.message_feedbacks SET rating='dislike',updated_at=?",
                                (db_instant(END),))
        self.assertFalse(verify(row))
        self.assertTrue(verify(dict(row, rating="dislike", version=row["version"]+10**6,
                                    occurred_us=row["occurred_us"]+10**6)))

    def test_identity_column_removal_and_non_user_messages_stop_only_that_flow(self):
        self.replica.messages([1])
        for name in (MESSAGES, FEEDBACK):
            for field in ("from_source", "from_end_user_id", "from_account_id"):
                with self.subTest(name=name, field=field):
                    self.replica.actual[name].remove(field)
                    with self.assertRaisesRegex(Closed, "MISSING_COLUMNS_" + name):
                        self.page(name)
                    self.replica.actual[name].add(field)
        self.replica.db.execute("UPDATE public.messages SET from_account_id=?", (key(800),))
        with self.assertRaisesRegex(Closed, "END_USER_UNVERIFIED"):
            self.page()
        self.assertEqual(self.queue.snapshot()["cursors"], [])
        self.assertEqual(self.page(RUNS)["rows"], 1)
