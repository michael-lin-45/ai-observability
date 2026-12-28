"""IF17 delivery contract. No external network, credentials, active host or background worker."""
from copy import deepcopy
import json
import secrets
import unittest
from unittest.mock import patch

from dify_obs_exporter import Closed, Loopback
from dify_obs_exporter.graph_delivery import GraphDelivery, _ledger, _Unknown
from dify_obs_exporter.graph_facts import Publication
from test_graph_reader import GraphReplica, SCOPE, key, reply

LOOKUP = "/api/v1/graph-runs/lookup"
TOPO = "/api/v1/graph-topologies"
RUN = "/api/v1/graph-runs"
RID = key(400)


class Source:
    def __init__(self, graph):
        pub = Publication.from_graph(SCOPE, "history", graph)
        self.ref = dict(tenant=SCOPE.tenant, system=SCOPE.system, app=SCOPE.app,
                        release=SCOPE.release, definition_version=SCOPE.definition_version,
                        run_id=RID, graph_id=pub.graph_id, snapshot_sha256=pub.snapshot_sha256)
        self.rights = {"definition", "executions"}

    def authorize(self, run, purpose):
        return run == RID and purpose in self.rights

    def resolve(self, run):
        return dict(self.ref)


class DeliveryTest(unittest.TestCase):
    def setUp(self):
        self.gateway = GraphReplica()
        self.addCleanup(self.gateway.db.close)
        graph = dict(nodes=[dict(id=n, data=dict(type=t)) for n, t in
                            (("a", "start"), ("b", "code"), ("c", "answer"))],
                     edges=[dict(source="a", target="b"), dict(source="b", target="c")])
        self.gateway.add_node(1, "a", "start")
        self.gateway.add_node(2, "b", "code", parent="a")
        self.gateway.add_node(3, "c", "answer")
        self.gateway.db.execute("""UPDATE public.workflow_runs SET status='succeeded',
            finished_at='2026-01-02T03:04:05.123400', total_steps=3, graph=?""", (json.dumps(graph),))
        self.gateway.db.commit()
        self.source = Source(graph)
        self.token = secrets.token_urlsafe(24)
        self.client = GraphDelivery(SCOPE, self.gateway, self.source, port=18080,
                                    credentials=lambda: self.token, enabled=True)
        self.paths, self.stored, self.fail = [], None, {}
        transport = patch.object(Loopback, "_request", side_effect=self.endpoint)
        transport.start()
        self.addCleanup(transport.stop)

    def endpoint(self, port, method, path, headers, body):
        self.assertEqual((port, method), (18080, "POST"))
        self.assertTrue(headers["Authorization"] == "Bearer " + self.token)
        self.paths.append(path)
        data = json.loads(body)
        hook = self.fail.get((path, self.paths.count(path)))
        if hook:
            override = hook(data)
            if override is not None:
                return override
        if path == LOOKUP:
            self.assertEqual(data, dict(systemKey=SCOPE.system, runId=RID))
            result = dict(found=False) if self.stored is None else dict(found=True, run=self.stored)
        elif path == TOPO:
            result = reply(data, True)
        else:
            self.assertEqual(path, RUN)
            self.stored = data
            result = dict(accepted=True)
        return 200, json.dumps(result).encode(), None

    def send(self):
        return self.client.deliver(RID)

    def seed(self):
        result = self.send()
        self.assertEqual(result["outcome"], "COMMITTED")
        self.assertEqual(self.paths, [LOOKUP, TOPO, LOOKUP, RUN, LOOKUP])
        self.paths.clear()
        return result

    def test_disabled_and_missing_grants(self):
        with self.assertRaisesRegex(Closed, "GRAPH_DISABLED"):
            GraphDelivery(SCOPE, self.gateway, self.source, port=18080, credentials=lambda: self.token)
        for purpose in ("executions", "definition"):
            self.source.rights = {purpose}
            with self.assertRaisesRegex(Closed, "GRAPH_DENIED"):
                self.send()
        self.assertEqual(self.paths, [])

    def test_native_source_opt_in_is_authoritative_and_reconciled(self):
        self.client = GraphDelivery(SCOPE, self.gateway, self.source, port=18080,
                                    credentials=lambda: self.token, enabled=True, bind_native_source=True)
        self.seed()
        self.assertEqual(self.stored["difySource"], dict(
            tenant=SCOPE.tenant, app=SCOPE.app, release=SCOPE.release))
        self.assertEqual(self.send()["outcome"], "UNCHANGED")
        self.paths.clear()
        self.stored["difySource"]["tenant"] = key(999)
        with self.assertRaisesRegex(Closed, "GRAPH_SOURCE_CONFLICT"):
            self.send()
        self.assertEqual(self.paths, [LOOKUP])

    def test_opt_in_can_bind_a_legacy_authoritative_run(self):
        self.seed()
        self.assertNotIn("difySource", self.stored)
        self.client = GraphDelivery(SCOPE, self.gateway, self.source, port=18080,
                                    credentials=lambda: self.token, enabled=True, bind_native_source=True)
        self.seed()
        self.assertEqual(self.stored["difySource"]["release"], SCOPE.release)

    def test_native_source_cannot_attest_a_legacy_extra_execution(self):
        self.seed()
        self.stored["executions"].append(dict(executionId=key(998), nodeId="c", index=9, predecessorNodeId=None))
        self.client = GraphDelivery(SCOPE, self.gateway, self.source, port=18080,
                                    credentials=lambda: self.token, enabled=True, bind_native_source=True)
        with self.assertRaisesRegex(Closed, "GRAPH_SOURCE_EXECUTION_SET_CONFLICT"):
            self.send()
        self.assertEqual(self.paths, [LOOKUP])

    def test_success_replay_and_time_equivalence(self):
        result = self.seed()
        self.assertNotIn(self.token, repr(result))
        self.assertEqual(result["topology"]["receipt"]["contentHash"], self.stored["contentHash"])
        self.assertEqual(self.stored["sourceStatus"], "succeeded")
        self.stored["finishedAt"] = "2026-01-02T11:04:05.123400000+08:00"
        self.stored["executions"].reverse()
        self.assertEqual(self.send()["outcome"], "UNCHANGED")
        self.assertEqual(self.paths, [LOOKUP])

    def test_non_success_terminal_status_and_replay(self):
        for status in ("partial-succeeded", "failed", "stopped"):
            with self.subTest(status=status):
                self.stored = None
                self.gateway.db.execute("UPDATE public.workflow_runs SET status=?,total_steps=1", (status,))
                self.gateway.db.commit()
                self.seed()
                self.assertEqual((self.stored["sourceStatus"], self.stored["totalSteps"],
                                  len(self.stored["executions"])), (status, 1, 3))
                self.assertEqual(self.send()["outcome"], "UNCHANGED")
                self.assertEqual(self.paths, [LOOKUP])
                self.paths.clear()

    def test_wrong_resolver_fields_and_domain(self):
        for k in tuple(self.source.ref):
            old = self.source.ref.pop(k)
            with self.assertRaisesRegex(Closed, "GRAPH_SOURCE_SCOPE"):
                self.send()
            self.source.ref[k] = old
        for k in ("tenant", "system", "app", "release", "definition_version", "run_id", "snapshot_sha256"):
            old = self.source.ref[k]
            self.source.ref[k] = "0"*64 if k == "snapshot_sha256" else "foreign"
            with self.assertRaises(Closed):
                self.send()
            self.source.ref[k] = old
        self.assertFalse(self.paths)

    def test_credentials_are_ephemeral_and_errors_sanitized(self):
        def broken():
            raise ValueError(self.token)
        self.client._credentials = broken
        with self.assertRaisesRegex(Closed, "^GRAPH_CREDENTIALS$") as failure:
            self.send()
        self.assertNotIn(self.token, str(failure.exception))
        self.assertEqual(self.paths, [])

    def test_no_false_absence(self):
        for status, raw in ((404, b""), (503, b""), (200, b'{"found":0}'), (200, b'{}'),
                            (200, b'{"found":false,"run":null}'), (200, b'{"found":true}'),
                            (200, b'{"found":true,"found":false}'), (200, b'{"found":false}'+b" "*65537)):
            self.fail[LOOKUP, 1] = lambda _: (status, raw, None)
            self.assertEqual(self.send()["outcome"], "UNKNOWN")
            self.assertEqual(self.paths, [LOOKUP])
            self.paths.clear()

    def test_required_ledger_fields(self):
        self.seed()
        for field in self.stored:
            bad = deepcopy(self.stored)
            del bad[field]
            with self.assertRaises(_Unknown):
                _ledger(dict(found=True, run=bad), SCOPE.system, RID)
        for field in self.stored["executions"][0]:
            bad = deepcopy(self.stored)
            del bad["executions"][0][field]
            with self.assertRaises(_Unknown):
                _ledger(dict(found=True, run=bad), SCOPE.system, RID)
        self.stored["executions"].append(self.stored["executions"][0])
        self.assertEqual(self.send()["outcome"], "UNKNOWN")
        self.assertEqual(self.paths, [LOOKUP])

    def test_skipped_is_not_receipt(self):
        for payload in (b'{"skipped":true}', b'{}', b'{"revision":1,"contentHash":"other","created":true}'):
            self.fail[TOPO, 1] = lambda _: (200, payload, None)
            self.assertEqual(self.send()["outcome"], "UNKNOWN")
            self.assertEqual(self.paths, [LOOKUP, TOPO, LOOKUP])
            self.paths.clear()

    def test_old_status_or_parent_can_be_filled(self):
        self.seed()
        self.stored["sourceStatus"] = None
        self.stored["executions"][1]["predecessorNodeId"] = None
        self.seed()
        self.assertEqual(self.stored["sourceStatus"], "succeeded")
        self.assertEqual(self.stored["executions"][1]["predecessorNodeId"], "a")

    def test_no_loss_from_earlier_subset(self):
        self.seed()
        self.stored["executions"].append(dict(executionId=key(920),nodeId="b",index=4,predecessorNodeId="a"))
        self.stored["executions"][2]["predecessorNodeId"] = "b"
        self.assertEqual(self.send()["outcome"], "UNCHANGED")
        self.assertEqual(self.paths, [LOOKUP])

    def test_reject_immutable_changes_before_publish(self):
        self.seed()
        original = deepcopy(self.stored)
        for field, value in (("totalSteps",9), ("graphId","other"), ("contentHash","0"*64),
                             ("difyWorkflowVersion","v2"), ("finishedAt","2026-01-02T03:04:05.123401Z"),
                             ("sourceStatus","partial-succeeded"), ("nodeId","x"), ("index",4),
                             ("predecessorNodeId","c")):
            self.stored = deepcopy(original)
            row = self.stored if field in self.stored else self.stored["executions"][1]
            row[field] = value
            with self.assertRaisesRegex(Closed, "CONFLICT"):
                self.send()
            self.assertEqual(self.paths, [LOOKUP])
            self.paths.clear()

    def test_readback_must_preserve_prior_rows(self):
        self.seed()
        self.stored["sourceStatus"] = None
        self.stored["executions"].append(dict(executionId=key(920),nodeId="b",index=4,predecessorNodeId="a"))
        # The fixture overwrites the list. A genuine merged response must keep the extra row.
        self.assertEqual(self.send()["outcome"], "UNKNOWN")
        self.assertEqual(self.paths.count(RUN), 1)

    def test_timeout_before_or_after_server_commit(self):
        def lost(data):
            self.stored = data
            raise TimeoutError
        self.fail[RUN,1] = lost
        self.seed()
        self.assertEqual(self.send()["outcome"], "UNCHANGED")
        self.assertEqual(self.paths, [LOOKUP])
        self.paths.clear()
        self.stored = None
        self.fail[RUN,1] = lambda _: (503, b"", None)
        self.assertEqual(self.send()["outcome"], "UNKNOWN")
        self.assertEqual(self.paths.count(RUN), 1)

    def test_ambiguous_after_write_never_blind_retries(self):
        self.fail[LOOKUP,3] = lambda _: (200, b'{"found":true}', None)
        self.assertEqual(self.send()["outcome"], "UNKNOWN")
        self.assertEqual(self.paths.count(RUN), 1)
        self.paths.clear()
        self.assertEqual(self.send()["outcome"], "UNCHANGED")
        self.assertEqual(self.paths, [LOOKUP])

    def test_changed_preimage_blocks_send(self):
        self.fail[LOOKUP,2] = lambda _: (503, b"", None)
        self.assertEqual(self.send()["outcome"], "UNKNOWN")
        self.assertNotIn(RUN, self.paths)

    def test_http_rejections(self):
        for status in (301,307,401,403,409):
            self.fail[LOOKUP,1] = lambda _: (status,b"",None)
            with self.assertRaises(Closed):
                self.send()
            self.assertEqual(self.paths, [LOOKUP])
            self.paths.clear()

    def test_revoked_before_run(self):
        self.fail[LOOKUP,2] = lambda _: self.source.rights.clear()
        with self.assertRaises(Closed):
            self.send()
        self.assertNotIn(RUN, self.paths)

    def test_source_changed_after_lookup(self):
        self.fail[LOOKUP,1] = lambda _: self.source.ref.update(graph_id="changed")
        with self.assertRaisesRegex(Closed, "GRAPH_SOURCE_CHANGED"):
            self.send()
        self.assertEqual(self.paths, [LOOKUP])

    def test_revocation_after_commit_is_unknown(self):
        def revoke(_):
            self.source.rights.clear()
        self.fail[RUN, 1] = revoke
        result = self.send()
        self.assertEqual(result["outcome"], "UNKNOWN")
        self.assertIn("receipt", result["topology"])
        self.assertEqual(self.paths.count(RUN), 1)
        self.assertIsNotNone(self.stored)

    def test_lost_ack_then_lookup_forbidden(self):
        def lost(data):
            self.stored = data
            raise TimeoutError
        self.fail[RUN, 1] = lost
        self.fail[LOOKUP, 3] = lambda _: (403, b"", None)
        result = self.send()
        self.assertEqual(result["outcome"], "UNKNOWN")
        self.assertIn("receipt", result["topology"])
        self.assertEqual(self.paths.count(RUN), 1)
        self.paths.clear()
        self.assertEqual(self.send()["outcome"], "UNCHANGED")
        self.assertEqual(self.paths, [LOOKUP])
