package com.observability.ingest;

/**
 * P12 topology intake. This is the storage port only.
 * Session events keep {@code graph_run_id} and {@code resume_of_graph_run_id}
 * as run identity; this table stores the graph definition those runs refer to.
 * Nothing in this build calls LangGraph or openJiuwen to collect a definition.
 */
public interface GraphTopologyPort {

    void upsert(String systemKey, String graphId, String source, String json);
}
