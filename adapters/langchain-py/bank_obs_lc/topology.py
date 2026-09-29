"""Topology reporter. Conditional edges without path_map fail the publish."""

from __future__ import annotations

import json


class ConditionalEdgeUndeclared(RuntimeError):
    pass


class TopologyModeBlocked(RuntimeError):
    pass


def assert_all_conditional_edges_declared(document: dict) -> None:
    for edge in document.get("edges") or []:
        if edge.get("conditional") and not edge.get("path_map"):
            source = edge.get("source")
            raise ConditionalEdgeUndeclared(f"conditional edge from {source} is missing path_map")


def classify_edges(declared: list[dict], traversed: list[dict]) -> list[dict]:
    """declared+traversed, declared+untraversed, or traversed with no source."""
    declared_pairs = {(edge.get("source"), edge.get("target")): edge for edge in declared}
    traversed_pairs = {(edge.get("source"), edge.get("target")) for edge in traversed}
    rows = []
    for pair, edge in declared_pairs.items():
        hit = pair in traversed_pairs
        rows.append({
            "source": pair[0],
            "target": pair[1],
            "style": "solid" if hit else "faint",
            "inferred": bool(edge.get("conditional")) and hit,
            "label": None if hit else "未走",
        })
    for edge in traversed:
        source = edge.get("source")
        target = edge.get("target")
        if (source, target) in declared_pairs:
            continue
        if source in (None, "", "__pregel_pull__"):
            rows.append({
                "source": None,
                "target": target,
                "style": "dashed",
                "inferred": False,
                "label": "来源未采集",
            })
        else:
            rows.append({
                "source": source,
                "target": target,
                "style": "solid",
                "inferred": False,
                "label": "PUSH",
            })
    return rows


class TopologyReporter:
    def __init__(self, port) -> None:
        self._port = port
        self._last: dict[tuple[str, str], str] = {}

    def report(self, document: dict, system_key: str, graph_id: str, mode: str = "static_api") -> dict:
        if mode == "server_api":
            raise TopologyModeBlocked("LC-Q4 LangGraph Server topology is not approved")
        assert_all_conditional_edges_declared(document)
        payload = json.dumps(document, ensure_ascii=False, sort_keys=True)
        key = (system_key, graph_id)
        if self._last.get(key) == payload:
            return {"skipped": True, "system_key": system_key, "graph_id": graph_id}
        self._last[key] = payload
        self._port.upsert(system_key, graph_id, "static_api", payload)
        return {"skipped": False, "system_key": system_key, "graph_id": graph_id}

    def report_app(
        self,
        app,
        system_key: str,
        graph_id: str,
        *,
        conditional_routes: dict[str, dict[str, str]],
        mode: str = "static_api",
    ) -> dict:
        """Publish the real graph plus route declarations lost by ``to_json``.

        LangGraph's JSON graph marks conditional edges but does not preserve the
        original ``path_map``. A publish manifest must supply it explicitly;
        missing or stale declarations fail closed instead of implying a path.
        """
        if mode == "server_api":
            raise TopologyModeBlocked("LC-Q4 LangGraph Server topology is not approved")
        document = app.get_graph(xray=True).to_json()
        for edge in document.get("edges") or []:
            if not edge.get("conditional"):
                continue
            route = conditional_routes.get(edge.get("source"))
            if not route or edge.get("target") not in route.values():
                raise ConditionalEdgeUndeclared(
                    f"conditional edge {edge.get('source')}->{edge.get('target')} "
                    "is missing a declared path_map target"
                )
            edge["path_map"] = dict(route)
        return self.report(document, system_key, graph_id, mode=mode)
