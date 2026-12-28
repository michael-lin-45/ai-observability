"""IF17 on the exporter's D1-shaped private SQLite replica. No PostgreSQL role claims."""
from contextlib import contextmanager
from copy import deepcopy
from dataclasses import replace
from hashlib import sha256
import json
from types import SimpleNamespace
import unittest

from dify_obs_exporter import Closed, PgGateway
from dify_obs_exporter.graph_facts import Prior, Publication
from dify_obs_exporter.graph_reader import read_graph
from dify_obs_exporter.source import NODES, RUNS
from test_reliable_source import Replica, SCOPE, key


def grant(scope, run, purpose):
    return scope == SCOPE and run == key(400) and purpose in ("executions", "definition")


def reply(request, created=False):
    raw = json.dumps(request["definition"], separators=(",", ":"), sort_keys=True).encode()
    return dict(contentHash=sha256(raw).hexdigest(), revision=2, created=created)


class GraphReplica(Replica):
    """Only translate the driver transaction surface, execute the actual SELECTs."""
    autocommit = True

    def __init__(self):
        super().__init__()
        self.info = SimpleNamespace(transaction_status=SimpleNamespace(name="IDLE"))
        self.steps = []

    @contextmanager
    def transaction(self, *, force_rollback):
        if not force_rollback or self.db.in_transaction:
            raise AssertionError
        self.db.execute("PRAGMA query_only=ON")
        self.db.execute("BEGIN")
        try:
            yield
        finally:
            self.db.rollback()
            self.db.execute("PRAGMA query_only=OFF")
            self.steps.append("rollback")

    def execute(self, sql):
        if sql != "SET TRANSACTION ISOLATION LEVEL REPEATABLE READ, READ ONLY":
            raise AssertionError
        self.steps.append("snapshot")

    def _verify_reader(self):
        if not self.db.in_transaction or self.steps[-1] != "snapshot":
            raise AssertionError
        self.steps.append("guard")

    def column_map(self, tables):
        if self.steps[-1] != "guard":
            raise AssertionError
        self.steps.append("schema")
        return super().column_map(tables)

    def add_node(self, i, node, kind, *, eid=None, parent=None, run=key(400), domain=SCOPE,
                 status="succeeded"):
        self.db.execute("""INSERT INTO public.workflow_node_executions
            (id,app_id,tenant_id,workflow_id,workflow_run_id,node_execution_id,node_id,
             node_type,predecessor_node_id,"index",status,created_at)
            VALUES(?,?,?,?,?,?,?,?,?,?,?,?)""",
            (key(800+i),domain.app,domain.tenant,domain.release,run,eid or key(900+i),
             node,kind,parent,i,status,"2026-01-02T00:00:00"))


class GraphReaderTest(unittest.TestCase):
    def setUp(self):
        self.g = GraphReplica()
        self.addCleanup(self.g.db.close)
        self.graph = dict(nodes=[dict(id="route",data=dict(type="if-else", title="PRIVATE TITLE")),
                                 dict(id="call",data=dict(type="http-request",inputs="PRIVATE BODY")),
                                 dict(id="alt",data=dict(type="answer"))],
                          edges=[dict(source="route",target="call",sourceHandle="true"),
                                 dict(source="route",target="alt",sourceHandle="false")])
        self.release = Publication.from_graph(SCOPE,"stable",self.graph)
        self.g.add_node(1,"route","if-else")
        self.g.add_node(2,"call","http-request",parent="route")
        self.g.add_node(3,"call","http-request")
        self.update()

    def update(self, status="partial-succeeded", end="2026-01-02 03:04:05.1234", steps=1):
        self.g.db.execute("UPDATE public.workflow_runs SET status=?,finished_at=?,total_steps=?,graph=?",
                          (status,end,steps,json.dumps(self.graph)))
        self.g.db.commit()

    def read(self, **options):
        args = dict(enabled=True, publication=self.release, authorize=grant)
        args.update(options)
        return read_graph(self.g, SCOPE, key(400), **args)

    def test_snapshot_and_receipt(self):
        self.g.add_node(4,"foreign","code",domain=replace(SCOPE,tenant=key(3020)))
        self.g.add_node(5,"other","code",run=key(401))
        self.g.db.commit()
        value = self.read()
        self.assertEqual(self.g.steps,["snapshot","guard","schema","rollback"])
        self.assertEqual(value.source_status,"partial-succeeded")
        self.assertEqual(value.finished_at,"2026-01-02T03:04:05.123400+00:00")
        self.assertEqual(value.total_steps,1)
        self.assertEqual(len(value.executions),3)
        self.assertNotIn("PRIVATE",repr(value))
        self.assertEqual(len(self.g.calls),2)
        top = value.topology_request(SCOPE,grant)
        self.assertEqual(top["difyNodeTypes"], {"route": "if-else", "call": "http-request", "alt": "answer"})
        self.assertEqual(top["definition"]["nodes"], [dict(id=n, label=n) for n in ("route","call","alt")])
        self.assertEqual(top["definition"]["edges"],[{"from":"route","cond":{"true":"call","false":"alt"}}])
        body = value.run_request(SCOPE,grant,top,reply(top,True),previous=Prior.ABSENT)
        self.assertEqual(set(body),{"systemKey","graphId","runId","contentHash","difyWorkflowVersion",
                                     "finishedAt","totalSteps","executions"})
        self.assertEqual([e["predecessorNodeId"] for e in body["executions"]],[None,"route",None])
        self.assertEqual(body,value.run_request(SCOPE,grant,top,reply(top),previous=body))
        self.assertEqual(len(body["executions"]),3)
        self.assertEqual(body["totalSteps"],1)

    def test_baseline_and_permissions(self):
        with self.assertRaisesRegex(Closed,"GRAPH_DISABLED"):
            read_graph(self.g,SCOPE,key(400),authorize=grant)
        with self.assertRaisesRegex(Closed,"GRAPH_DENIED"):
            self.read(authorize=lambda s,r,p: p!="executions")
        self.assertEqual(self.g.steps,[])
        self.g.autocommit = False
        with self.assertRaisesRegex(Closed,"GRAPH_CONNECTION"):
            self.read()
        self.g.autocommit = True
        self.g._verify_reader = lambda: (_ for _ in ()).throw(Closed("READER_SCOPE"))
        with self.assertRaisesRegex(Closed,"READER_SCOPE"):
            self.read()
        self.assertEqual(self.g.steps,["snapshot","rollback"])
        self.assertEqual(self.g.calls,[])

    def test_legacy_count_normal(self):
        self.update("succeeded",steps=3)
        view = self.read()
        self.assertEqual(view.total_steps,len(view.executions))
        self.assertFalse(hasattr(view,"executionListComplete"))

    def test_definition_right_withdrawn(self):
        for first in (False,True):
            grants = iter([first,False])
            view = self.read(authorize=lambda s,r,p: p=="executions" or next(grants))
            self.assertEqual("r.graph" in self.g.calls[-2][0],first)
            self.assertIn("DEFINITION_DENIED",view.gaps)
            self.assertIsNone(view.publication)
            self.assertIsNone(view.definition_json)
            self.assertEqual(len(view.executions),3)

    def test_expired_grant_and_malformed_authorization(self):
        grants = iter([True,False])
        with self.assertRaisesRegex(Closed,"GRAPH_DENIED"):
            self.read(publication=None,authorize=lambda *_: next(grants))
        with self.assertRaisesRegex(Closed,"GRAPH_DENIED"):
            self.read(authorize=lambda *_: 1)

    def test_unknown_terminal(self):
        for status in ("running", "paused", "scheduled"):
            with self.subTest(status=status):
                self.update(status=status)
                with self.assertRaisesRegex(Closed,"GRAPH_UNSUPPORTED_STATUS"):
                    self.read()

    def test_failed_and_stopped_preserve_only_terminal_execution_facts(self):
        self.g.add_node(4,"call","http-request",parent="call",status="exception")
        self.g.add_node(5,"alt","answer",parent="route",status="stopped")
        for status in ("failed", "stopped"):
            self.update(status=status)
            facts = self.read()
            self.assertEqual(facts.source_status, status)
            self.assertEqual([(row.execution_id, row.predecessor, row.status) for row in facts.executions[-2:]],
                             [(key(904), None, "exception"), (key(905), "route", "stopped")])
        self.g.add_node(6,"alt","answer",status="running")
        self.g.db.commit()
        with self.assertRaisesRegex(Closed,"GRAPH_NODE_TERMINAL"):
            self.read()

    def test_loop_restart_and_container_boundary_do_not_create_business_edges(self):
        self.graph["nodes"].extend([
            dict(id="cycle",data=dict(type="loop")),
            dict(id="loop-start",data=dict(type="loop-start",loop_id="cycle")),
            dict(id="work",parentId="cycle",data=dict(type="code")),
        ])
        self.graph["edges"].append(dict(source="loop-start",target="work"))
        self.g.add_node(4,"cycle","loop")
        self.g.add_node(5,"loop-start","loop-start",parent="cycle")
        self.g.add_node(6,"work","code",parent="loop-start")
        self.g.add_node(7,"loop-start","loop-start",parent="work")
        self.g.add_node(8,"work","code",parent="loop-start")
        self.update()
        release = Publication.from_graph(SCOPE,"stable",self.graph)
        facts = self.read(publication=release)
        self.assertEqual([row.predecessor for row in facts.executions[-4:]],
                         [None, "loop-start", None, "loop-start"])
        self.g.add_node(9,"work","code",parent="alt")
        self.g.db.commit()
        with self.assertRaisesRegex(Closed,"GRAPH_UNDECLARED_EDGE"):
            self.read(publication=release)

    def test_unknown_node_type_is_never_exported(self):
        self.graph["nodes"].append(dict(id="custom",data=dict(type="customer-private-name")))
        self.update()
        facts = self.read(publication=Publication.from_graph(SCOPE,"stable",self.graph))
        self.assertEqual(facts.topology_request(SCOPE,grant)["difyNodeTypes"]["custom"], "other")
        self.assertNotIn("customer-private-name", repr(facts))

    def test_empty_executions(self):
        self.g.db.execute("DELETE FROM public.workflow_node_executions")
        self.g.db.commit()
        with self.assertRaisesRegex(Closed,"GRAPH_NO_EXECUTIONS"):
            self.read()

    def test_replay_missing_ledger_and_conflicting_node(self):
        plan = self.read()
        top = plan.topology_request(SCOPE,grant)
        ok = reply(top)
        with self.assertRaisesRegex(Closed,"BINDING_CONFLICT"):
            plan.run_request(SCOPE,grant,top,ok,previous=None)
        original = plan.run_request(SCOPE,grant,top,ok,previous=Prior.ABSENT)
        for field,value in (("nodeId","alt"),("index",9)):
            prior = deepcopy(original)
            prior["executions"][1].update(predecessorNodeId=None,**{field:value})
            with self.assertRaisesRegex(Closed,"REPLAY_CONFLICT"):
                plan.run_request(SCOPE,grant,top,ok,previous=prior)

    def test_missing_handle(self):
        del self.graph["edges"][0]["sourceHandle"]
        self.update()
        with self.assertRaisesRegex(Closed,"GRAPH_BRANCH"):
            self.read(publication=Publication.from_graph(SCOPE,"stable",self.graph))

    def test_unknown_run_rejects_cross_domain(self):
        self.g.db.execute("UPDATE public.workflow_runs SET tenant_id=?",(key(9000),))
        self.g.db.commit()
        with self.assertRaisesRegex(Closed,"GRAPH_RUN_SCOPE"):
            self.read()

    def test_execution_only_never_reads_graph(self):
        self.g.db.set_authorizer(lambda action, table, column, *_:
            1 if (table,column)==(RUNS,"graph") else 0)
        value = self.read(publication=None,authorize=lambda s,r,p:p=="executions")
        self.assertEqual(len(value.executions),3)
        self.assertIn("NO_PUBLICATION",value.gaps)
        self.assertNotIn("r.graph",self.g.calls[0][0])
        with self.assertRaisesRegex(Closed,"GRAPH_NOT_BOUND"):
            value.topology_request(SCOPE,grant)
        with self.assertRaisesRegex(Closed,"GRAPH_NOT_BOUND"):
            value.run_request(SCOPE,grant,{},{},previous=Prior.ABSENT)

    def test_missing_optional_columns(self):
        self.g.actual[RUNS].remove("graph")
        self.g.actual[NODES].remove("predecessor_node_id")
        value = self.read()
        self.assertIn("NO_SNAPSHOT",value.gaps)
        self.assertIn("NO_PREDECESSOR_COLUMN",value.gaps)
        self.assertTrue(all(row.predecessor is None for row in value.executions))
        self.assertIsNone(value.definition_json)

    def test_missing_required_columns(self):
        for table, field in ((RUNS,"total_steps"),(RUNS,"finished_at"),(NODES,"index"),(NODES,"node_execution_id")):
            self.g.actual[table].remove(field)
            with self.assertRaisesRegex(Closed,"MISSING_COLUMNS"):
                self.read()
            self.g.actual[table].add(field)
        self.assertEqual(self.g.calls,[])

    def test_read_limit_and_duplicate(self):
        self.g.db.execute("INSERT INTO public.workflow_node_executions SELECT * FROM public.workflow_node_executions")
        self.g.db.commit()
        with self.assertRaisesRegex(Closed,"ROW_LIMIT"):
            self.read(max_rows=5)
        self.assertEqual(len(self.read(max_rows=6).executions),3)

    def test_conflicting_duplicate(self):
        self.g.add_node(4,"call","http-request",eid=key(902))
        self.g.db.commit()
        with self.assertRaisesRegex(Closed,"EXECUTION_CONFLICT"):
            self.read()

    def test_unfinished_and_wrong_release(self):
        self.update(end=None)
        with self.assertRaisesRegex(Closed,"NOT_ENDED"):
            self.read()
        self.assertEqual(len(self.g.calls),1)
        for k in ("system","app","tenant","release","definition_version","partition"):
            with self.assertRaisesRegex(Closed,"PUBLICATION_SCOPE"):
                self.read(publication=replace(self.release,scope=replace(SCOPE,**{k:"other"})))

    def test_wrong_version_in_database(self):
        self.g.db.execute("UPDATE public.workflow_runs SET version='other'")
        self.g.db.commit()
        with self.assertRaisesRegex(Closed,"RUN_SCOPE"):
            self.read()

    def test_mismatched_publication(self):
        with self.assertRaisesRegex(Closed,"SNAPSHOT_MISMATCH"):
            self.read(publication=replace(self.release,snapshot_sha256="0"*64))

    def test_conditional_and_oversize(self):
        self.graph["edges"][1]["sourceHandle"]="true"
        self.update()
        with self.assertRaisesRegex(Closed,"GRAPH_BRANCH"):
            self.read(publication=Publication.from_graph(SCOPE,"stable",self.graph))

    def test_too_large(self):
        self.graph["nodes"].extend(dict(id=f"node-{i}",data=dict(type="code")) for i in range(360))
        self.update()
        with self.assertRaisesRegex(Closed,"DEFINITION_LIMIT"):
            self.read(publication=Publication.from_graph(SCOPE,"stable",self.graph))

    def test_receipt_scope_revocation_and_replay(self):
        plan = self.read()
        top = plan.topology_request(SCOPE,grant)
        ok = reply(top)
        for bad in ({},dict(ok,revision=True),dict(ok,contentHash="0"*64),dict(ok,created=None)):
            with self.assertRaisesRegex(Closed,"GRAPH_RECEIPT"):
                plan.run_request(SCOPE,grant,top,bad,previous=Prior.ABSENT)
        for wrong in (dict(top,systemKey="other"),dict(top,difyWorkflowVersion="other")):
            with self.assertRaisesRegex(Closed,"GRAPH_SUBMISSION"):
                plan.run_request(SCOPE,grant,wrong,ok,previous=Prior.ABSENT)
        with self.assertRaisesRegex(Closed,"GRAPH_DENIED"):
            plan.run_request(SCOPE,lambda s,r,p:p!="definition",top,ok,previous=Prior.ABSENT)
        body = plan.run_request(SCOPE,grant,top,ok,previous=Prior.ABSENT)
        with self.assertRaisesRegex(Closed,"BINDING_CONFLICT"):
            plan.run_request(SCOPE,grant,top,ok,previous=dict(body,runId=key(2500)))
        prior = deepcopy(body)
        prior["executions"][1]["predecessorNodeId"]="alt"
        with self.assertRaisesRegex(Closed,"REPLAY_CONFLICT"):
            plan.run_request(SCOPE,grant,top,ok,previous=prior)
        prior["executions"][1]["predecessorNodeId"]=None
        self.assertEqual(plan.run_request(SCOPE,grant,top,ok,previous=prior),body)
