"""Topology for Dify chatflows: DSL skeleton XOR traversed path.

Two sources combine (74 §A4):

* **declared** — the Console-exported DSL (structured, stable). ``sourceHandle``
  on an edge is the conditional-branch marker.
* **traversed** — ``workflow_node_executions.predecessor_node_id`` -> ``node_id``
  gives the path actually taken on a run.

Publishing is idempotent on the payload: an unchanged graph does not create a new
revision (mirrors 58 DD-L8). Conditional edges without a branch handle fail the
publish instead of implying a path that was never declared.
"""

from __future__ import annotations

import json

CONDITIONAL_NODE_TYPES = {"if-else", "question-classifier", "condition"}
DISPLAY_NODE_TYPES = frozenset({
    "start", "end", "answer", "llm", "knowledge-retrieval", "if-else", "code",
    "template-transform", "question-classifier", "http-request", "tool", "datasource",
    "variable-aggregator", "variable-assigner", "loop", "loop-start", "loop-end",
    "iteration", "iteration-start", "parameter-extractor", "assigner",
    "document-extractor", "list-operator", "agent", "human-input", "condition",
})


class ConditionalEdgeUndeclared(RuntimeError):
    pass


class GraphDefinitionTooLarge(RuntimeError):
    pass


# graph.definition is a topology snapshot, not a copy of the node config.
MAX_GRAPH_DEFINITION_CHARS = 8192
DROPPED_FIELDS = (
    "node.type",
    "node.data except type",
    "node title",
    "node position and viewport",
    "edge id, targetHandle, and edge data",
)


def dsl_to_document(dsl: dict) -> dict:
    """Normalise a Dify chatflow DSL into ``{nodes, edges}``.

    Accepts either the full export (``workflow.graph``) or a bare graph object.
    """
    graph = dsl.get("workflow", {}).get("graph", dsl.get("graph", dsl))
    nodes = []
    for node in graph.get("nodes") or []:
        data = node.get("data") or {}
        nodes.append(
            {
                "id": node.get("id"),
                "type": data.get("type") or node.get("type"),
                "containers": (node.get("parentId"), data.get("loop_id"), data.get("iteration_id")),
            }
        )
    conditional_ids = {n["id"] for n in nodes if n["type"] in CONDITIONAL_NODE_TYPES}
    edges = []
    for edge in graph.get("edges") or []:
        source = edge.get("source")
        edges.append(
            {
                "source": source,
                "target": edge.get("target"),
                "sourceHandle": edge.get("sourceHandle"),
                "conditional": source in conditional_ids,
            }
        )
    return {"nodes": nodes, "edges": edges}


def to_graph_definition(dsl: dict, graph_id: str | None = None) -> dict:
    """Convert a Dify graph into the platform ``graph.definition`` shape.

    The result is nodes with ``id`` and ``label``, plain edges ``from``/``to``,
    and conditional edges ``from`` plus ``cond``. Node prompts, models, retrieval
    settings, condition expressions, coordinates, and iteration bodies are not
    represented. Callers must keep ``dropped`` with the payload.
    """
    document = dsl_to_document(dsl)
    nodes = [
        {"id": node["id"], "label": node["id"]}
        for node in document["nodes"]
        if node.get("id")
    ]
    dropped = list(DROPPED_FIELDS)
    types = {node.get("type") for node in document["nodes"]}
    if types & {"iteration", "loop"}:
        dropped.append("iteration or loop body stays one node; inner steps are not expanded")
    conditional: dict[str, dict[str, str]] = {}
    edges: list[dict] = []
    for edge in document["edges"]:
        source = edge.get("source")
        target = edge.get("target")
        if not source or not target:
            continue
        if edge.get("conditional"):
            conditional.setdefault(source, {})[str(edge.get("sourceHandle"))] = target
        else:
            edges.append({"from": source, "to": target})
    for source, mapping in conditional.items():
        edges.append({"from": source, "cond": mapping})
    definition: dict = {"nodes": nodes, "edges": edges}
    if graph_id:
        definition["graphId"] = graph_id
    return {"definition": definition, "dropped": dropped}


def graph_definition_json(dsl: dict, graph_id: str | None = None) -> str:
    payload = json.dumps(
        to_graph_definition(dsl, graph_id)["definition"],
        ensure_ascii=False,
        sort_keys=True,
    )
    if len(payload) > MAX_GRAPH_DEFINITION_CHARS:
        raise GraphDefinitionTooLarge(
            f"graph.definition is {len(payload)} chars; limit is {MAX_GRAPH_DEFINITION_CHARS}"
        )
    return payload


def assert_conditional_edges_declared(document: dict) -> None:
    for edge in document.get("edges") or []:
        if edge.get("conditional") and not edge.get("sourceHandle"):
            raise ConditionalEdgeUndeclared(
                f"conditional edge from {edge.get('source')} has no sourceHandle branch"
            )


def traversed_edges(executions: list[dict]) -> list[tuple[str, str]]:
    """``predecessor_node_id -> node_id`` pairs actually executed on a run."""
    pairs: list[tuple[str, str]] = []
    for row in executions:
        node = row.get("node_id")
        predecessor = row.get("predecessor_node_id")
        if node and predecessor:
            pairs.append((predecessor, node))
    return pairs


def merge_paths(declared: list[dict], executions: list[dict]) -> list[dict]:
    """Combine the declared skeleton with the traversed run into render rows."""
    declared_pairs = {(e.get("source"), e.get("target")): e for e in declared}
    traversed = set(traversed_edges(executions))
    rows: list[dict] = []
    for pair, edge in declared_pairs.items():
        hit = pair in traversed
        rows.append(
            {
                "source": pair[0],
                "target": pair[1],
                "style": "solid" if hit else "faint",
                "branch": edge.get("sourceHandle"),
                "inferred": bool(edge.get("conditional")) and hit,
                "label": None if hit else "未走",
            }
        )
    for pair in traversed:
        if pair in declared_pairs:
            continue
        rows.append(
            {
                "source": pair[0],
                "target": pair[1],
                "style": "dashed",
                "branch": None,
                "inferred": False,
                "label": "DSL 未声明",
            }
        )
    return rows


class TopologyReporter:
    def __init__(self, port) -> None:
        self._port = port
        self._last: dict[tuple[str, str], str] = {}

    def report(self, dsl: dict, system_key: str, graph_id: str, source: str = "workflow_snapshot") -> dict:
        document = dsl_to_document(dsl)
        assert_conditional_edges_declared(document)
        converted = to_graph_definition(dsl, graph_id)
        payload = graph_definition_json(dsl, graph_id)
        key = (system_key, graph_id)
        if self._last.get(key) == payload:
            return {"skipped": True, "system_key": system_key, "graph_id": graph_id}
        self._port.upsert(system_key, graph_id, source, payload)
        self._last[key] = payload
        return {
            "skipped": False,
            "system_key": system_key,
            "graph_id": graph_id,
            "dropped": converted["dropped"],
        }
