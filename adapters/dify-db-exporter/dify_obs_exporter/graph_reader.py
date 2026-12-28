"""Optional IF17 exact-run reader. No cursor, checkpoint, queue, or outbound I/O."""
from __future__ import annotations

from . import source, topology
from .graph_facts import GraphFacts, Publication, RUN_TERMINAL_STATUSES, _definition, _executions, _grant
from .puller import _sort_key
from .reliable import Closed, Scope, alias, number, require, uid

_RUN = """
SELECT r.status,r.finished_at,r.total_steps{graph}
FROM public.workflow_runs r
WHERE r.tenant_id=%s AND r.app_id=%s AND r.workflow_id=%s AND r.version=%s AND r.id=%s
LIMIT 2
"""
_NODES = """
SELECT n.node_execution_id,n.node_id,n.node_type,{parent},n."index",n.status
FROM public.workflow_node_executions n
JOIN public.workflow_runs r ON n.workflow_run_id=r.id AND n.tenant_id=r.tenant_id
 AND n.app_id=r.app_id AND n.workflow_id=r.workflow_id
WHERE r.tenant_id=%s AND r.app_id=%s AND r.workflow_id=%s AND r.version=%s AND r.id=%s
ORDER BY n."index",n.id LIMIT %s
"""


def read_graph(gateway, scope, run_id, *, authorize, publication=None, enabled=False, max_rows=4096):
    """Use a dedicated idle PgGateway. Omit publication for execution-only access.

    The host resolves scope, run, grants and historical publication before calling.
    max_rows is a local safety bound on physical rows, never a completeness test.
    """
    require(enabled is True, "GRAPH_DISABLED")
    require(type(scope) is Scope, "GRAPH_SCOPE")
    scope.validate()
    run_id = uid(run_id)
    params = (uid(scope.tenant), uid(scope.app), uid(scope.release), scope.definition_version, run_id)
    require(number(max_rows, 1, 10000), "GRAPH_LIMIT")
    _grant(authorize, scope, run_id, "executions")
    denied = False
    if publication is not None:
        require(type(publication) is Publication and publication.scope == scope
                and alias(publication.graph_id), "GRAPH_PUBLICATION_SCOPE")
        denied = not _grant(authorize, scope, run_id, "definition", optional=True)
    try:
        conn = gateway._conn
        require(conn.autocommit is True and conn.info.transaction_status.name == "IDLE", "GRAPH_CONNECTION")
        with conn.transaction(force_rollback=True):
            conn.execute("SET TRANSACTION ISOLATION LEVEL REPEATABLE READ, READ ONLY")
            gateway._verify_reader()
            columns = gateway.column_map((source.RUNS, source.NODES))
            source.schema(columns, source.NODES, False)
            require({"finished_at", "total_steps"} <= set(columns[source.RUNS])
                    and "index" in columns[source.NODES], "GRAPH_MISSING_COLUMNS")
            graph = publication is not None and not denied and "graph" in columns[source.RUNS]
            parent = "predecessor_node_id" in columns[source.NODES]
            with conn.cursor() as cur:
                cur.execute(_RUN.format(graph=",r.graph" if graph else ""), params)
                runs = cur.fetchall()
                require(len(runs) == 1, "GRAPH_RUN_SCOPE")
                status, end, steps = runs[0][:3]
                finish = _sort_key(end)
                require(finish is not None, "GRAPH_NOT_ENDED")
                require(status in RUN_TERMINAL_STATUSES, "GRAPH_UNSUPPORTED_STATUS")
                require(number(steps, 0, 2**31 - 1), "GRAPH_STEPS")
                cur.execute(_NODES.format(parent="n.predecessor_node_id" if parent else "NULL"),
                            (*params, max_rows + 1))
                rows = cur.fetchall()
                require(len(rows) <= max_rows, "GRAPH_ROW_LIMIT")
        facts = _executions(rows)
        gaps = []
        definition, display_types, dropped = None, (), ()
        if not parent:
            gaps.append("NO_PREDECESSOR_COLUMN")
        _grant(authorize, scope, run_id, "executions")
        if denied or (graph and not _grant(authorize, scope, run_id, "definition", optional=True)):
            gaps.append("DEFINITION_DENIED")
            publication = None
        elif not graph or runs[0][3] is None:
            gaps.append("NO_PUBLICATION" if publication is None else "NO_SNAPSHOT")
            publication = None
        else:
            definition, display_types, dropped, facts = _definition(runs[0][3], publication, facts)
        return GraphFacts(scope, run_id, status, finish.isoformat(), steps, facts,
                          publication, definition, dropped, tuple(gaps), display_types)
    except Closed:
        raise
    except topology.GraphDefinitionTooLarge:
        raise Closed("GRAPH_DEFINITION_LIMIT") from None
    except topology.ConditionalEdgeUndeclared:
        raise Closed("GRAPH_BRANCH") from None
    except Exception:
        raise Closed("GRAPH_READ_FAILED") from None
