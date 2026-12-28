"""IF17. Immutable execution evidence and request builders for the existing writer."""
from __future__ import annotations

from dataclasses import dataclass, replace
from enum import Enum
from hashlib import sha256
import json
from uuid import UUID

from . import topology
from .reliable import Closed, Scope, alias, number, require, uid

RUN_TERMINAL_STATUSES = frozenset({"succeeded", "partial-succeeded", "failed", "stopped"})
NODE_TERMINAL_STATUSES = frozenset({"succeeded", "failed", "exception", "stopped"})


def _unique(items):
    result = {}
    for key, value in items:
        require(key not in result, "GRAPH_DUPLICATE_FIELD")
        result[key] = value
    return result


def _object(raw):
    if isinstance(raw, str):
        raw = json.loads(raw, object_pairs_hook=_unique)
    require(isinstance(raw, dict), "GRAPH_FORMAT")
    return raw


def _sha(document):
    encoded = json.dumps(document, ensure_ascii=False, sort_keys=True, separators=(",", ":"), allow_nan=False)
    return sha256(encoded.encode("utf-8")).hexdigest()


@dataclass(frozen=True)
class Publication:
    """Trusted historical catalogue entry. Never derive this from the run being checked."""
    scope: Scope
    graph_id: str
    snapshot_sha256: str

    @classmethod
    def from_graph(cls, scope, graph_id, published_graph):
        scope.validate()
        require(alias(graph_id), "GRAPH_ID")
        try:
            return cls(scope, graph_id, _sha(_object(published_graph)))
        except (TypeError, ValueError, RecursionError):
            raise Closed("GRAPH_PUBLICATION") from None


@dataclass(frozen=True)
class Execution:
    execution_id: str
    node_id: str
    node_type: str
    predecessor: str | None
    index: int
    status: str

    def wire(self):
        return dict(executionId=self.execution_id, nodeId=self.node_id,
                    predecessorNodeId=self.predecessor, index=self.index)


def _executions(rows):
    facts = {}
    for key, node, kind, predecessor, index, status in rows:
        if isinstance(key, UUID):
            key = uid(key)
        require(alias(key) and alias(node) and alias(kind), "GRAPH_NODE_ID")
        require(predecessor is None or alias(predecessor), "GRAPH_PARENT_ID")
        require(number(index, 0, 2**31 - 1), "GRAPH_INDEX")
        require(status in NODE_TERMINAL_STATUSES, "GRAPH_NODE_TERMINAL")
        fact = Execution(key, node, kind, predecessor, index, status)
        require(facts.setdefault(key, fact) == fact, "GRAPH_EXECUTION_CONFLICT")
    require(facts, "GRAPH_NO_EXECUTIONS")
    return tuple(sorted(facts.values(), key=lambda e: (e.index, e.execution_id)))


def _definition(raw, publication, executions):
    graph = _object(raw)
    require(_sha(graph) == publication.snapshot_sha256, "GRAPH_SNAPSHOT_MISMATCH")
    document = topology.dsl_to_document(graph)
    nodes = {}
    for n in document["nodes"]:
        key = n["id"]
        require(alias(key) and key not in nodes and alias(n["type"]), "GRAPH_DECLARATION")
        nodes[key] = n["type"]
    require(nodes, "GRAPH_EMPTY")
    edges, handles = set(), set()
    topology.assert_conditional_edges_declared(document)
    for edge in document["edges"]:
        start, end = edge["source"], edge["target"]
        require(start in nodes and end in nodes, "GRAPH_DANGLING_EDGE")
        edges.add((start, end))
        if edge["conditional"]:
            handle = edge["sourceHandle"]
            require(alias(handle) and (start, handle) not in handles, "GRAPH_BRANCH")
            handles.add((start, handle))
    branches = {node for node, _ in handles}
    require(all(kind not in topology.CONDITIONAL_NODE_TYPES or node in branches
                for node, kind in nodes.items()), "GRAPH_NO_BRANCH")
    containers = {}
    for node in document["nodes"]:
        explicit, *memberships = node["containers"]
        parents = {p for p in memberships if alias(p) and nodes.get(p) in ("loop", "iteration")}
        if alias(explicit) and nodes.get(explicit) in ("loop", "iteration"):
            parents = {explicit}
        if len(parents) == 1 and node["id"] not in parents:
            containers[node["id"]] = parents.pop()
    first_index = {}
    validated = []
    for fact in executions:
        require(nodes.get(fact.node_id) == fact.node_type, "GRAPH_UNDECLARED_NODE")
        node, parent = fact.node_id, fact.predecessor
        if parent is not None and (parent, node) not in edges:
            repeated = parent == node and first_index.get(node, fact.index) < fact.index
            boundary = containers.get(node) == parent or containers.get(parent) == node
            restart = (nodes[node] in ("loop-start", "iteration-start") and node in containers
                       and containers.get(parent) == containers[node])
            require(repeated or boundary or restart, "GRAPH_UNDECLARED_EDGE")
            # Keep the exact execution key. A runtime container transition or
            # a repeated execution does not establish a declared business edge.
            fact = replace(fact, predecessor=None)
        first_index.setdefault(node, fact.index)
        validated.append(fact)
    # Titles, inputs and configuration must not leave the reader.
    skeleton = {"nodes": [{"id": k, "data": {"type": v}} for k, v in nodes.items()],
                "edges": document["edges"]}
    payload = topology.graph_definition_json(skeleton, publication.graph_id)
    dropped = topology.to_graph_definition(skeleton, publication.graph_id)["dropped"]
    display_types = tuple((node, kind if kind in topology.DISPLAY_NODE_TYPES else "other")
                          for node, kind in nodes.items())
    return payload, display_types, tuple(dropped), tuple(validated)


class Prior(Enum):
    ABSENT = "verified absent"


@dataclass(frozen=True)
class GraphFacts:
    scope: Scope
    run_id: str
    source_status: str
    finished_at: str
    total_steps: int
    executions: tuple[Execution, ...]
    publication: Publication | None
    definition_json: str | None
    dropped: tuple[str, ...]
    gaps: tuple[str, ...]
    display_types: tuple[tuple[str, str], ...] = ()

    def _check(self, scope, authorize):
        require(scope == self.scope and self.publication is not None
                and self.publication.scope == scope and self.definition_json, "GRAPH_NOT_BOUND")
        _grant(authorize, scope, self.run_id, "executions")
        _grant(authorize, scope, self.run_id, "definition")

    def topology_request(self, scope, authorize):
        self._check(scope, authorize)
        return dict(systemKey=scope.system, graphId=self.publication.graph_id,
                    difyWorkflowVersion=scope.definition_version, source="workflow_snapshot",
                    definition=json.loads(self.definition_json), difyNodeTypes=dict(self.display_types))

    def run_request(self, scope, authorize, submitted, receipt, *, previous):
        """Use only the synchronous reply for this exact submitted topology."""
        expected = self.topology_request(scope, authorize)
        require(submitted == expected, "GRAPH_SUBMISSION")
        require(isinstance(receipt, dict) and number(receipt.get("revision"))
                and type(receipt.get("created")) is bool
                and receipt.get("contentHash") == _sha(expected["definition"]), "GRAPH_RECEIPT")
        body = dict(systemKey=scope.system, graphId=self.publication.graph_id,
                    runId=self.run_id, contentHash=receipt["contentHash"],
                    difyWorkflowVersion=scope.definition_version, finishedAt=self.finished_at,
                    totalSteps=self.total_steps, executions=[e.wire() for e in self.executions])
        if previous is not Prior.ABSENT:
            _compatible(previous, body)
        return body


def _compatible(previous, current):
    """An older replay may omit rows. It cannot replace a binding or overwrite a known parent."""
    require(isinstance(previous, dict) and all(previous.get(k) == v for k, v in current.items()
                                               if k != "executions"), "GRAPH_BINDING_CONFLICT")
    rows = previous.get("executions")
    require(isinstance(rows, list) and rows, "GRAPH_PRIOR_ROWS")
    incoming = {e["executionId"]: e for e in current["executions"]}
    seen = set()
    for row in rows:
        require(isinstance(row, dict) and alias(row.get("executionId"))
                and row["executionId"] not in seen and alias(row.get("nodeId"))
                and number(row.get("index"), 0, 2**31 - 1)
                and "predecessorNodeId" in row and (row["predecessorNodeId"] is None
                or alias(row["predecessorNodeId"])), "GRAPH_PRIOR_ROWS")
        seen.add(row["executionId"])
        new = incoming.get(row["executionId"])
        if new is not None:
            old_parent, new_parent = row["predecessorNodeId"], new["predecessorNodeId"]
            require(row["nodeId"] == new["nodeId"] and row["index"] == new["index"]
                    and (not old_parent or not new_parent or old_parent == new_parent),
                    "GRAPH_REPLAY_CONFLICT")


def _grant(authorize, scope, run_id, purpose, *, optional=False):
    try:
        allowed = authorize(scope, run_id, purpose)
    except Exception:
        raise Closed("GRAPH_AUTH_UNAVAILABLE") from None
    if optional and allowed is False:
        return False
    require(allowed is True, "GRAPH_DENIED")
    return True
