-- DEMO H2 schema only. Production must supply target-specific 信创 DB migrations and contract tests.
CREATE TABLE IF NOT EXISTS obs_ingest_mutation_lock (
    slot INTEGER PRIMARY KEY
);
CREATE TABLE IF NOT EXISTS obs_migration_state (
    migration_key VARCHAR(128) PRIMARY KEY,
    batch_id VARCHAR(64) NOT NULL,
    cutoff_user_id BIGINT,
    state VARCHAR(16) NOT NULL,
    started_at TIMESTAMP,
    completed_at TIMESTAMP,
    evidence_ref VARCHAR(256)
);
ALTER TABLE obs_migration_state ADD COLUMN IF NOT EXISTS backup_captured BOOLEAN;
ALTER TABLE obs_migration_state ADD COLUMN IF NOT EXISTS frozen_fact_rows BIGINT;
ALTER TABLE obs_migration_state ADD COLUMN IF NOT EXISTS frozen_fact_max_id BIGINT;
ALTER TABLE obs_migration_state ADD COLUMN IF NOT EXISTS source_config_hash VARCHAR(64);
-- B1-R06/R07 §N.1.2：一次性迁移的隔离清单——无可靠出处或歧义的旧行等待人工裁决，
-- 迁移重跑按 migration_key 覆盖为最新快照；绝不自动指定 Demo、不无条件 UPDATE producer。
CREATE TABLE IF NOT EXISTS obs_migration_isolation (
    id BIGINT AUTO_INCREMENT,
    migration_key VARCHAR(128) NOT NULL,
    session_id VARCHAR(128) NOT NULL,
    system_key VARCHAR(64),
    reason_code VARCHAR(64) NOT NULL,
    detail VARCHAR(512),
    created_at TIMESTAMP NOT NULL,
    PRIMARY KEY (id)
);
CREATE INDEX IF NOT EXISTS idx_obs_migration_isolation_key ON obs_migration_isolation(migration_key);
-- 指标聚合表（写入 Schema）
CREATE TABLE IF NOT EXISTS metrics_agg (
    system_key VARCHAR(64) NOT NULL,
    id BIGINT AUTO_INCREMENT,
    metric_name VARCHAR(128) NOT NULL,
    tags VARCHAR(512),
    "value" DOUBLE NOT NULL,
    agg_window VARCHAR(16) NOT NULL,
    "timestamp" TIMESTAMP NOT NULL,
    PRIMARY KEY (id)
);
CREATE INDEX IF NOT EXISTS idx_metrics_name_ts ON metrics_agg(metric_name, "timestamp");
CREATE INDEX IF NOT EXISTS idx_metrics_window ON metrics_agg(agg_window);

-- 权威指标事实表：Prometheus 仅作可替换热层，本表/生产信创 DB 不依赖 remote-write。
-- tags_json 使用可移植文本，避免依赖 PostgreSQL/MySQL 专有 JSON 类型。
CREATE TABLE IF NOT EXISTS metric_fact (
    system_key VARCHAR(64) NOT NULL,
    id BIGINT AUTO_INCREMENT,
    fingerprint VARCHAR(64) NOT NULL,
    metric_id VARCHAR(32) NOT NULL,
    canonical_name VARCHAR(192) NOT NULL,
    window_start TIMESTAMP NOT NULL,
    window_end TIMESTAMP NOT NULL,
    agg_window VARCHAR(16) NOT NULL,
    metric_value DOUBLE,
    sample_count DOUBLE,
    sample_sum DOUBLE,
    p50 DOUBLE,
    p95 DOUBLE,
    p99 DOUBLE,
    bucket_counts_json CLOB,
    explicit_bounds_json CLOB,
    instrument_type VARCHAR(32) NOT NULL,
    temporality VARCHAR(32) NOT NULL,
    tags_json CLOB,
    source VARCHAR(32) NOT NULL,
    status VARCHAR(32) NOT NULL,
    observed_at TIMESTAMP NOT NULL,
    ingested_at TIMESTAMP NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_metric_fact_fingerprint UNIQUE (fingerprint)
);
CREATE INDEX IF NOT EXISTS idx_metric_fact_query
    ON metric_fact(metric_id, agg_window, window_end);
CREATE INDEX IF NOT EXISTS idx_metric_fact_observed
    ON metric_fact(observed_at);

-- 非权威兼容链路（Redis/metrics_agg）的批次幂等闸门；权威 MetricFact 成功后才写入。
CREATE TABLE IF NOT EXISTS metric_ingest_batch (
    id BIGINT AUTO_INCREMENT,
    fingerprint VARCHAR(64) NOT NULL,
    claimed_at TIMESTAMP NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_metric_ingest_batch_fingerprint UNIQUE (fingerprint)
);
CREATE INDEX IF NOT EXISTS idx_metric_ingest_batch_claimed
    ON metric_ingest_batch(claimed_at);

-- DEMO H2 forward migration for databases created before raw temporality support.
-- Production DDL is intentionally delegated to the selected bank database adapter.
ALTER TABLE metric_fact ADD COLUMN IF NOT EXISTS bucket_counts_json CLOB;
ALTER TABLE metric_fact ADD COLUMN IF NOT EXISTS explicit_bounds_json CLOB;
ALTER TABLE metric_fact ADD COLUMN IF NOT EXISTS source_series_key VARCHAR(64);
ALTER TABLE metric_fact ADD COLUMN IF NOT EXISTS instrument_type VARCHAR(32) DEFAULT 'GAUGE' NOT NULL;
ALTER TABLE metric_fact ADD COLUMN IF NOT EXISTS temporality VARCHAR(32) DEFAULT 'GAUGE' NOT NULL;

-- Span 表
CREATE TABLE IF NOT EXISTS spans (
    system_key VARCHAR(64) NOT NULL,
    id BIGINT AUTO_INCREMENT,
    trace_id VARCHAR(64) NOT NULL,
    span_id VARCHAR(64) NOT NULL,
    parent_span_id VARCHAR(64),
    service_name VARCHAR(64),
    operation_name VARCHAR(256),
    kind VARCHAR(16),
    start_time TIMESTAMP NOT NULL,
    end_time TIMESTAMP,
    duration_ms BIGINT,
    clock_skew_reason VARCHAR(64),
    status_code VARCHAR(16),
    attributes CLOB,
    PRIMARY KEY (id)
);
CREATE INDEX IF NOT EXISTS idx_spans_trace ON spans(trace_id);
ALTER TABLE spans ADD COLUMN IF NOT EXISTS clock_skew_reason VARCHAR(64);
CREATE INDEX IF NOT EXISTS idx_spans_time ON spans(start_time);
CREATE INDEX IF NOT EXISTS idx_spans_opname ON spans(operation_name);
-- 0910 性能整改：业务 trace 枚举（findBusinessTracePageSince / findBusinessTraceIdsSince）
-- 的覆盖索引——start_time 打头支持时间窗 seek，且含 trace_id+operation_name，使枚举扫描
-- 不回表读大 attributes TEXT 列（584MB 表实测业务 trace COUNT 3.4s → 0.8s）
CREATE INDEX IF NOT EXISTS idx_spans_time_trace_op ON spans(start_time, trace_id, operation_name);
-- 已有窄列/非LOB字符串由 SchemaInitializer 按元数据一次升级为 CLOB。
-- 不在本脚本先转 TEXT 再在末段转 CLOB，避免恢复大库每次两次重建。

-- 日志表
CREATE TABLE IF NOT EXISTS logs (
    system_key VARCHAR(64) NOT NULL,
    id BIGINT AUTO_INCREMENT,
    trace_id VARCHAR(64),
    span_id VARCHAR(64),
    "level" VARCHAR(16) NOT NULL,
    service_name VARCHAR(64),
    message TEXT NOT NULL,
    "timestamp" TIMESTAMP NOT NULL,
    attributes TEXT,
    PRIMARY KEY (id)
);
-- 已有 VARCHAR(1024) 等窄列由 SchemaInitializer 按元数据一次扩容。
CREATE INDEX IF NOT EXISTS idx_logs_time ON logs("timestamp");
CREATE INDEX IF NOT EXISTS idx_logs_trace ON logs(trace_id);
CREATE INDEX IF NOT EXISTS idx_logs_level ON logs("level");

-- ============================================================
-- ★ Phase 1 P0 新增表（8张）
-- ============================================================

-- 1. sessions — 会话聚合表
CREATE TABLE IF NOT EXISTS sessions (
    system_key VARCHAR(64) NOT NULL,
    id BIGINT AUTO_INCREMENT,
    session_id VARCHAR(128) NOT NULL,
    user_id VARCHAR(64),
    channel VARCHAR(32),
    start_time TIMESTAMP NOT NULL,
    end_time TIMESTAMP,
    duration_seconds BIGINT,
    turn_count INT DEFAULT 0,
    intent_flow VARCHAR(1024),
    total_tokens BIGINT DEFAULT 0,
    status VARCHAR(32),
    satisfaction_rating VARCHAR(16),
    satisfaction_reason VARCHAR(512),
    PRIMARY KEY (id)
);
CREATE INDEX IF NOT EXISTS idx_sessions_lookup ON sessions(session_id);
CREATE INDEX IF NOT EXISTS idx_sessions_time ON sessions(start_time);
CREATE INDEX IF NOT EXISTS idx_sessions_user ON sessions(user_id);
CREATE INDEX IF NOT EXISTS idx_sessions_status ON sessions(status);
-- 20260828: 毫秒精度时长（秒级取整导致单轮会话"0ms"误导）
ALTER TABLE sessions ADD COLUMN IF NOT EXISTS duration_ms BIGINT;

-- 2. session_turns — 会话轮次明细表
CREATE TABLE IF NOT EXISTS session_turns (
    system_key VARCHAR(64) NOT NULL,
    id BIGINT AUTO_INCREMENT,
    session_id VARCHAR(128) NOT NULL,
    turn_id VARCHAR(128),
    sequence_no BIGINT,
    turn_number INT NOT NULL,
    user_message TEXT,
    ai_response TEXT,
    intent VARCHAR(64),
    agent_path VARCHAR(256),
    confidence DOUBLE,
    duration_ms BIGINT,
    tokens INT,
    status VARCHAR(32),
    trace_id VARCHAR(64),
    graph_run_id VARCHAR(128),
    payload_ref VARCHAR(128),
    payload_available BOOLEAN DEFAULT FALSE,
    "timestamp" TIMESTAMP NOT NULL,
    PRIMARY KEY (id)
);
CREATE INDEX IF NOT EXISTS idx_turns_sid ON session_turns(session_id);
CREATE INDEX IF NOT EXISTS idx_turns_trace ON session_turns(trace_id);

-- 2a. answer_feedback — 回答级反馈事实（session satisfaction 仍只服务 BUS-015）
CREATE TABLE IF NOT EXISTS answer_feedback (
    id BIGINT AUTO_INCREMENT,
    session_id VARCHAR(128) NOT NULL,
    answer_id VARCHAR(128) NOT NULL,
    user_id_hash VARCHAR(64) NOT NULL,
    rating VARCHAR(16) NOT NULL,
    reason VARCHAR(512),
    created_at TIMESTAMP NOT NULL,
    updated_at TIMESTAMP NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_answer_feedback_user UNIQUE (answer_id, user_id_hash)
);
CREATE INDEX IF NOT EXISTS idx_answer_feedback_session ON answer_feedback(session_id);
CREATE INDEX IF NOT EXISTS idx_answer_feedback_created ON answer_feedback(created_at);

-- Preserve replaced ratings for end-of-window feedback queries.
CREATE TABLE IF NOT EXISTS answer_feedback_revision (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    feedback_id BIGINT NOT NULL,
    rating VARCHAR(16) NOT NULL,
    effective_at TIMESTAMP NOT NULL,
    CONSTRAINT fk_answer_feedback_revision FOREIGN KEY (feedback_id) REFERENCES answer_feedback(id) ON DELETE CASCADE,
    CONSTRAINT uk_answer_feedback_revision UNIQUE (feedback_id, effective_at)
);

-- 2b. answer_presented — 客户端实际呈现且可评价的回答事实（QLT-021/022/023）
CREATE TABLE IF NOT EXISTS answer_presented (
    id BIGINT AUTO_INCREMENT,
    event_id VARCHAR(128) NOT NULL,
    session_id VARCHAR(128) NOT NULL,
    turn_id VARCHAR(128) NOT NULL,
    answer_id VARCHAR(128) NOT NULL,
    user_id_hash VARCHAR(64) NOT NULL,
    intent VARCHAR(64),
    answer_status VARCHAR(32) NOT NULL,
    presented_at TIMESTAMP NOT NULL,
    presentation_version INT,
    source VARCHAR(64),
    app_version VARCHAR(32),
    PRIMARY KEY (id),
    CONSTRAINT uk_answer_presented_event UNIQUE (event_id)
);
CREATE INDEX IF NOT EXISTS idx_answer_presented_time ON answer_presented(presented_at);
CREATE INDEX IF NOT EXISTS idx_answer_presented_session ON answer_presented(session_id);
CREATE INDEX IF NOT EXISTS idx_answer_presented_answer ON answer_presented(answer_id);

-- 3. agent_performance — Agent性能快照表
CREATE TABLE IF NOT EXISTS agent_performance (
    system_key VARCHAR(64) NOT NULL,
    id BIGINT AUTO_INCREMENT,
    agent_name VARCHAR(64),
    agent_level VARCHAR(8),
    model VARCHAR(64),
    call_count INT DEFAULT 0,
    total_duration_ms BIGINT DEFAULT 0,
    ttft_p50_ms BIGINT,
    ttft_p95_ms BIGINT,
    tpot_p50_ms BIGINT,
    tpot_p95_ms BIGINT,
    total_tokens_in BIGINT DEFAULT 0,
    total_tokens_out BIGINT DEFAULT 0,
    error_count INT DEFAULT 0,
    agg_window VARCHAR(16),
    "timestamp" TIMESTAMP NOT NULL,
    PRIMARY KEY (id)
);
CREATE INDEX IF NOT EXISTS idx_ap_agent ON agent_performance(agent_name, "timestamp");

-- 4. token_cost — Token成本明细表
CREATE TABLE IF NOT EXISTS token_cost (
    system_key VARCHAR(64) NOT NULL,
    id BIGINT AUTO_INCREMENT,
    intent VARCHAR(64),
    model VARCHAR(64),
    call_count INT DEFAULT 0,
    tokens_in BIGINT DEFAULT 0,
    tokens_out BIGINT DEFAULT 0,
    agg_window VARCHAR(16),
    "timestamp" TIMESTAMP NOT NULL,
    PRIMARY KEY (id)
);
CREATE INDEX IF NOT EXISTS idx_tc_intent ON token_cost(intent, "timestamp");

-- 5. tool_calls — 工具调用记录表
CREATE TABLE IF NOT EXISTS tool_calls (
    system_key VARCHAR(64) NOT NULL,
    id BIGINT AUTO_INCREMENT,
    trace_id VARCHAR(64),
    tool_name VARCHAR(128),
    call_count INT DEFAULT 0,
    success_count INT DEFAULT 0,
    fail_count INT DEFAULT 0,
    avg_duration_ms BIGINT,
    p95_duration_ms BIGINT,
    error_rate DOUBLE,
    typical_errors VARCHAR(512),
    provider VARCHAR(64) DEFAULT 'banking-api',
    agg_window VARCHAR(16),
    "timestamp" TIMESTAMP NOT NULL,
    PRIMARY KEY (id)
);
CREATE INDEX IF NOT EXISTS idx_mcp_name ON tool_calls(tool_name, "timestamp");

-- 6. skill_stats — Skill业务效果统计表（P1实现，P0建表但暂不使用）
-- CREATE TABLE IF NOT EXISTS skill_stats (
--     id BIGINT AUTO_INCREMENT,
--     skill_name VARCHAR(128) NOT NULL,
--     intent VARCHAR(64),
--     total_calls INT DEFAULT 0,
--     success_calls INT DEFAULT 0,
--     completion_rate DOUBLE,
--     avg_duration_ms DOUBLE,
--     avg_turns DOUBLE,
--     drop_off_rate DOUBLE,
--     window_start TIMESTAMP NOT NULL,
--     window_end TIMESTAMP NOT NULL,
--     PRIMARY KEY (id)
-- );
-- CREATE INDEX IF NOT EXISTS idx_ss_skill ON skill_stats(skill_name);
-- CREATE INDEX IF NOT EXISTS idx_ss_window ON skill_stats(window_start);

-- 7. alert_rules — 告警规则定义表
CREATE TABLE IF NOT EXISTS alert_rules (
    id BIGINT AUTO_INCREMENT,
    rule_name VARCHAR(128) NOT NULL,
    metric_name VARCHAR(128),
    threshold DOUBLE,
    operator VARCHAR(8),
    duration_seconds INT,
    severity VARCHAR(16),
    enabled BOOLEAN DEFAULT TRUE,
    notify_channels VARCHAR(256),
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id)
);

-- Latest evaluation and pending breach anchors for registered systems.
CREATE TABLE IF NOT EXISTS alert_rule_system_states (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    rule_id BIGINT NOT NULL,
    system_key VARCHAR(64) NOT NULL,
    rule_version INT NOT NULL,
    breach_started_at TIMESTAMP(9),
    current_value DOUBLE,
    data_source_status VARCHAR(32) NOT NULL DEFAULT 'UNAVAILABLE',
    last_evaluated_at TIMESTAMP(9),
    active_fingerprint VARCHAR(64),
    CONSTRAINT uk_alert_rule_system_state UNIQUE (rule_id, system_key),
    CONSTRAINT fk_alert_rule_system_state_rule FOREIGN KEY (rule_id)
        REFERENCES alert_rules(id) ON DELETE CASCADE
);

ALTER TABLE alert_rule_system_states ADD COLUMN IF NOT EXISTS current_value DOUBLE;
ALTER TABLE alert_rule_system_states ADD COLUMN IF NOT EXISTS data_source_status VARCHAR(32) NOT NULL DEFAULT 'UNAVAILABLE';
ALTER TABLE alert_rule_system_states ADD COLUMN IF NOT EXISTS last_evaluated_at TIMESTAMP(9);
ALTER TABLE alert_rule_system_states ADD COLUMN IF NOT EXISTS active_fingerprint VARCHAR(64);

-- 8. alert_events — 告警事件记录表
CREATE TABLE IF NOT EXISTS alert_events (
    system_key VARCHAR(64) NOT NULL,
    id BIGINT AUTO_INCREMENT,
    rule_id BIGINT,
    rule_name VARCHAR(128),
    severity VARCHAR(16),
    status VARCHAR(32),
    triggered_at TIMESTAMP,
    resolved_at TIMESTAMP,
    message TEXT,
    PRIMARY KEY (id)
);
CREATE INDEX IF NOT EXISTS idx_ae_time ON alert_events(triggered_at);

-- ============================================================
-- Redis metrics snapshot table - periodic snapshots of Redis gauge/counter metrics
-- ============================================================
CREATE TABLE IF NOT EXISTS redis_metrics_snapshot (
    id BIGINT AUTO_INCREMENT,
    metric_key VARCHAR(256) NOT NULL,
    metric_type VARCHAR(16) NOT NULL,
    metric_value DOUBLE,
    tags VARCHAR(512),
    "timestamp" TIMESTAMP NOT NULL,
    PRIMARY KEY (id)
);
CREATE INDEX IF NOT EXISTS idx_rms_key_ts ON redis_metrics_snapshot(metric_key, "timestamp");
CREATE INDEX IF NOT EXISTS idx_rms_ts ON redis_metrics_snapshot("timestamp");

-- ============================================================
-- ★ Phase 2 V4 增强（T-N / T-B / T-M / T-L）
-- ============================================================

-- T-N 待定项 B：reRoute 原报文透传标记（sessions / session_turns）
ALTER TABLE sessions ADD COLUMN IF NOT EXISTS reroute_triggered BOOLEAN DEFAULT FALSE;
ALTER TABLE session_turns ADD COLUMN IF NOT EXISTS reroute_triggered BOOLEAN DEFAULT FALSE;
ALTER TABLE session_turns ADD COLUMN IF NOT EXISTS turn_id VARCHAR(128);
ALTER TABLE session_turns ADD COLUMN IF NOT EXISTS sequence_no BIGINT;
ALTER TABLE session_turns ADD COLUMN IF NOT EXISTS graph_run_id VARCHAR(128);
ALTER TABLE session_turns ADD COLUMN IF NOT EXISTS payload_ref VARCHAR(128);
ALTER TABLE session_turns ADD COLUMN IF NOT EXISTS payload_available BOOLEAN DEFAULT FALSE;

-- ============================================================
-- SessionEvent v1.0: Inbox / append-only facts / quarantine
-- ============================================================
CREATE TABLE IF NOT EXISTS session_event_inbox (
    system_key VARCHAR(64) NOT NULL,
    id BIGINT AUTO_INCREMENT,
    producer VARCHAR(64) NOT NULL,
    event_id VARCHAR(64) NOT NULL,
    session_id VARCHAR(128) NOT NULL,
    sequence_no BIGINT NOT NULL,
    status VARCHAR(16) NOT NULL,
    received_at TIMESTAMP NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_session_inbox_producer_event UNIQUE (producer, event_id)
);
CREATE INDEX IF NOT EXISTS idx_session_inbox_session_sequence
    ON session_event_inbox(producer, session_id, sequence_no);

CREATE TABLE IF NOT EXISTS session_fact_events (
    system_key VARCHAR(64) NOT NULL,
    id BIGINT AUTO_INCREMENT,
    schema_version VARCHAR(16) NOT NULL,
    event_id VARCHAR(64) NOT NULL,
    event_type VARCHAR(64) NOT NULL,
    occurred_at TIMESTAMP NOT NULL,
    producer VARCHAR(64) NOT NULL,
    session_id VARCHAR(128) NOT NULL,
    turn_id VARCHAR(128),
    sequence_no BIGINT NOT NULL,
    trace_id VARCHAR(64),
    graph_run_id VARCHAR(128),
    resume_of_graph_run_id VARCHAR(128),
    graph_id VARCHAR(128),
    status VARCHAR(32),
    payload_ref VARCHAR(128),
    safe_projection_json CLOB NOT NULL,
    received_at TIMESTAMP NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_session_fact_producer_event UNIQUE (producer, event_id),
    CONSTRAINT uk_session_fact_sequence UNIQUE (producer, session_id, sequence_no)
);
CREATE INDEX IF NOT EXISTS idx_session_fact_rebuild
    ON session_fact_events(session_id, sequence_no);

-- Framework-neutral ReliableFact delivery outbox. Payload is an approved projection supplied
-- by the producer; consumers must remain idempotent because delivery is at-least-once.
CREATE TABLE IF NOT EXISTS reliable_fact_outbox (
    system_key VARCHAR(64) NOT NULL,
    id BIGINT AUTO_INCREMENT,
    idempotency_key VARCHAR(128) NOT NULL,
    payload_sha256 CHAR(64) NOT NULL,
    safe_payload_json CLOB NOT NULL,
    status VARCHAR(24) NOT NULL,
    attempt_count INT NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMP NOT NULL,
    lease_until TIMESTAMP,
    claim_token VARCHAR(64),
    last_result VARCHAR(32) NOT NULL,
    created_at TIMESTAMP NOT NULL,
    updated_at TIMESTAMP NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_reliable_fact_outbox_key UNIQUE (idempotency_key)
);

CREATE TABLE IF NOT EXISTS session_event_quarantine (
    system_key VARCHAR(64) NOT NULL,
    id BIGINT AUTO_INCREMENT,
    schema_version VARCHAR(16),
    event_id VARCHAR(64) NOT NULL,
    producer VARCHAR(64) NOT NULL,
    session_id VARCHAR(128),
    payload_digest VARCHAR(64) NOT NULL,
    reason_code VARCHAR(64) NOT NULL,
    received_at TIMESTAMP NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_session_quarantine_producer_event UNIQUE (producer, event_id)
);
CREATE INDEX IF NOT EXISTS idx_session_quarantine_time
    ON session_event_quarantine(received_at);

-- T-B 告警引擎 DDL 增强（§3.2③）
ALTER TABLE alert_rules ADD COLUMN IF NOT EXISTS evaluation_interval INT DEFAULT 30;
ALTER TABLE alert_rules ADD COLUMN IF NOT EXISTS last_evaluated_at TIMESTAMP;
ALTER TABLE alert_rules ADD COLUMN IF NOT EXISTS current_value DOUBLE;
ALTER TABLE alert_rules ADD COLUMN IF NOT EXISTS metric_id VARCHAR(32);
ALTER TABLE alert_rules ADD COLUMN IF NOT EXISTS scope_json VARCHAR(1024);
ALTER TABLE alert_rules ADD COLUMN IF NOT EXISTS aggregation VARCHAR(32) DEFAULT 'LAST_VALUE';
ALTER TABLE alert_rules ADD COLUMN IF NOT EXISTS agg_window VARCHAR(16) DEFAULT '5m';
ALTER TABLE alert_rules ADD COLUMN IF NOT EXISTS labels_json VARCHAR(1024);
ALTER TABLE alert_rules ADD COLUMN IF NOT EXISTS data_source_status VARCHAR(32) DEFAULT 'AVAILABLE';
ALTER TABLE alert_rules ADD COLUMN IF NOT EXISTS rule_version INT DEFAULT 1;
ALTER TABLE alert_rules ADD COLUMN IF NOT EXISTS breach_started_at TIMESTAMP;
ALTER TABLE alert_rules ADD COLUMN IF NOT EXISTS source VARCHAR(32) DEFAULT 'CUSTOM';
ALTER TABLE alert_rules ADD COLUMN IF NOT EXISTS catalog_metric_id VARCHAR(32);
ALTER TABLE alert_rules ADD COLUMN IF NOT EXISTS sync_mode VARCHAR(16) NOT NULL DEFAULT 'AUTO';
ALTER TABLE alert_rules ADD COLUMN IF NOT EXISTS catalog_operator_at_lock VARCHAR(16);
ALTER TABLE alert_rules ADD COLUMN IF NOT EXISTS threshold_tier VARCHAR(16);
ALTER TABLE alert_rules ADD COLUMN IF NOT EXISTS catalog_version VARCHAR(64);

-- The legacy managed rule severity identifies the tier previously used by evaluation.
-- Its historical dictionary version is unknown until the row is synchronized.
UPDATE alert_rules
SET threshold_tier = CASE UPPER(severity) WHEN 'CRITICAL' THEN 'RISK' ELSE 'WARNING' END
WHERE UPPER(source) = 'CATALOG_SYNC'
  AND sync_mode = 'AUTO'
  AND threshold_tier IS NULL
  AND UPPER(severity) IN ('WARNING', 'CRITICAL');

ALTER TABLE alert_events ADD COLUMN IF NOT EXISTS notified_channels VARCHAR(128);
ALTER TABLE alert_events ADD COLUMN IF NOT EXISTS notify_result VARCHAR(64);
ALTER TABLE alert_events ADD COLUMN IF NOT EXISTS suppression_count INT DEFAULT 0;
ALTER TABLE alert_events ADD COLUMN IF NOT EXISTS fingerprint VARCHAR(64);
ALTER TABLE alert_events ADD COLUMN IF NOT EXISTS metric_id VARCHAR(32);
ALTER TABLE alert_events ADD COLUMN IF NOT EXISTS rule_version INT;
ALTER TABLE alert_events ADD COLUMN IF NOT EXISTS observed_value DOUBLE;
ALTER TABLE alert_events ADD COLUMN IF NOT EXISTS threshold DOUBLE;
ALTER TABLE alert_events ADD COLUMN IF NOT EXISTS system_key VARCHAR(64);
ALTER TABLE alert_events ADD COLUMN IF NOT EXISTS sample_size BIGINT;
ALTER TABLE alert_events ADD COLUMN IF NOT EXISTS evidence_window_start TIMESTAMP;
ALTER TABLE alert_events ADD COLUMN IF NOT EXISTS evidence_window_end TIMESTAMP;
ALTER TABLE alert_events ADD COLUMN IF NOT EXISTS source_status VARCHAR(32);
ALTER TABLE alert_events ADD COLUMN IF NOT EXISTS evidence_source VARCHAR(64);
ALTER TABLE alert_events ADD COLUMN IF NOT EXISTS resolve_reason VARCHAR(64);
ALTER TABLE alert_events ADD COLUMN IF NOT EXISTS ack_by VARCHAR(64);
ALTER TABLE alert_events ADD COLUMN IF NOT EXISTS ack_at TIMESTAMP;
ALTER TABLE alert_events ADD COLUMN IF NOT EXISTS ack_note VARCHAR(512);
CREATE UNIQUE INDEX IF NOT EXISTS uk_alert_event_fingerprint ON alert_events(fingerprint);
CREATE INDEX IF NOT EXISTS idx_ae_system_time ON alert_events(system_key, triggered_at);

-- T-M P20 提示词版本化（§3.4①）
CREATE TABLE IF NOT EXISTS prompt_versions (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    prompt_key VARCHAR(64) NOT NULL,
    version INT NOT NULL,
    content CLOB NOT NULL,
    model VARCHAR(64),
    status VARCHAR(16) DEFAULT 'DRAFT',
    description VARCHAR(256),
    created_by VARCHAR(64),
    created_at TIMESTAMP,
    UNIQUE (prompt_key, version)
);
CREATE INDEX IF NOT EXISTS idx_pv_key_status ON prompt_versions(prompt_key, status);

-- T-L P13 三层边界治理审计表（§3.3②，本轮先建表不接业务）
CREATE TABLE IF NOT EXISTS ai_action_audit (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    prompt_version_id BIGINT,
    action_key VARCHAR(64),
    boundary VARCHAR(8) DEFAULT 'L3',
    suggested_by VARCHAR(64),
    approved_by VARCHAR(64),
    status VARCHAR(16) DEFAULT 'PENDING',
    created_at TIMESTAMP,
    executed_at TIMESTAMP
);

-- ============================================================
-- ★ V23 新增：业务埋点表（M1/M2 真实业务埋点）
-- ============================================================

CREATE TABLE IF NOT EXISTS business_events (
    system_key VARCHAR(64) NOT NULL,
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    event_id    VARCHAR(128),            -- 客户端幂等键；旧客户端可为空
    session_id  VARCHAR(64),
    trace_id    VARCHAR(64),
    user_id     VARCHAR(64),
    agent       VARCHAR(64),
    event_type  VARCHAR(32) NOT NULL,   -- mbank_card_click / mbank_human_click
    card_type   VARCHAR(32),            -- 仅 mbank_card_click：卡片业务类型
    source      VARCHAR(32),            -- 仅 mbank_human_click：chat_bar|card_menu|timeout（可 groupBy）
    channel     VARCHAR(32),
    page        VARCHAR(64),
    duration_ms BIGINT,
    result      VARCHAR(16),
    app_version VARCHAR(32),
    endpoint    VARCHAR(128),
    created_at  TIMESTAMP
);
-- Existing H2 files predate these columns; keep startup migration idempotent.
ALTER TABLE business_events ADD COLUMN IF NOT EXISTS event_id VARCHAR(128);
ALTER TABLE business_events ADD COLUMN IF NOT EXISTS page VARCHAR(64);
ALTER TABLE business_events ADD COLUMN IF NOT EXISTS duration_ms BIGINT;
ALTER TABLE business_events ADD COLUMN IF NOT EXISTS result VARCHAR(16);
ALTER TABLE business_events ADD COLUMN IF NOT EXISTS app_version VARCHAR(32);
ALTER TABLE business_events ADD COLUMN IF NOT EXISTS endpoint VARCHAR(128);
ALTER TABLE business_events ADD COLUMN IF NOT EXISTS turn_id VARCHAR(128);
-- Bound card interactions (79 supplement §5.3): trusted composite attribution only;
-- legacy rows keep NULL and are never auto-claimed into a system.
ALTER TABLE business_events ADD COLUMN IF NOT EXISTS system_key VARCHAR(64);
ALTER TABLE business_events ADD COLUMN IF NOT EXISTS producer VARCHAR(64);
CREATE INDEX IF NOT EXISTS idx_business_events_system_producer
    ON business_events(system_key, producer, event_type);
ALTER TABLE business_events ADD COLUMN IF NOT EXISTS suggestion_id VARCHAR(128);
ALTER TABLE business_events ADD COLUMN IF NOT EXISTS exposure_id VARCHAR(128);
ALTER TABLE business_events ADD COLUMN IF NOT EXISTS position_index INT;
ALTER TABLE business_events ADD COLUMN IF NOT EXISTS search_id VARCHAR(128);
ALTER TABLE business_events ADD COLUMN IF NOT EXISTS card_id VARCHAR(128);
ALTER TABLE business_events ADD COLUMN IF NOT EXISTS flow_id VARCHAR(128);
ALTER TABLE business_events ADD COLUMN IF NOT EXISTS product_code VARCHAR(128);
ALTER TABLE business_events ADD COLUMN IF NOT EXISTS purchase_order_key VARCHAR(64);
CREATE UNIQUE INDEX IF NOT EXISTS ux_be_purchase_order ON business_events(purchase_order_key);
ALTER TABLE business_events ADD COLUMN IF NOT EXISTS business_type VARCHAR(64);
ALTER TABLE business_events ADD COLUMN IF NOT EXISTS action_type VARCHAR(32);
ALTER TABLE business_events ADD COLUMN IF NOT EXISTS outcome_reason VARCHAR(32);
-- Settled-turn push (WP-6): the bank stack closes each admitted turn once with these three
-- facts, so RUN-016 / AGT-002 read the platform database instead of pulling process memory.
ALTER TABLE business_events ADD COLUMN IF NOT EXISTS admitted_at TIMESTAMP;
ALTER TABLE business_events ADD COLUMN IF NOT EXISTS technical_outcome VARCHAR(16);
ALTER TABLE business_events ADD COLUMN IF NOT EXISTS inference_status VARCHAR(32);
CREATE INDEX IF NOT EXISTS idx_be_settled_turn
    ON business_events(system_key, event_type, admitted_at);
CREATE UNIQUE INDEX IF NOT EXISTS ux_be_event_id ON business_events(event_id);
CREATE INDEX IF NOT EXISTS idx_be_type_time ON business_events(event_type, created_at);
CREATE INDEX IF NOT EXISTS idx_be_sid       ON business_events(session_id);
CREATE INDEX IF NOT EXISTS idx_be_src       ON business_events(event_type, source);  -- 按 source 聚合索引

-- 指标展示配置（驾驶舱槽位 + 监控显隐），全员一份。
CREATE TABLE IF NOT EXISTS display_config (
    system_key VARCHAR(64),
    id BIGINT PRIMARY KEY,
    payload_json CLOB NOT NULL,
    config_version INT NOT NULL,
    updated_at TIMESTAMP NOT NULL
);
-- v2: preserve the exact pre-upgrade document without replacing active configuration.
ALTER TABLE display_config ADD COLUMN IF NOT EXISTS legacy_payload_json CLOB;

-- 版本化指标字典。YAML 只负责空库初始化；ACTIVE 是运行时目录真值。
CREATE TABLE IF NOT EXISTS metric_catalog_version (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    version_code VARCHAR(64) NOT NULL UNIQUE,
    state VARCHAR(16) NOT NULL,
    source_type VARCHAR(24) NOT NULL,
    source_sha256 VARCHAR(64),
    content_sha256 VARCHAR(64) NOT NULL,
    content_hash_version INT NOT NULL DEFAULT 1,
    base_version_id BIGINT,
    row_count INT NOT NULL,
    revision BIGINT NOT NULL,
    created_by VARCHAR(64) NOT NULL,
    created_at TIMESTAMP NOT NULL,
    published_by VARCHAR(64),
    published_at TIMESTAMP,
    change_summary VARCHAR(512)
);
ALTER TABLE metric_catalog_version
    ADD COLUMN IF NOT EXISTS content_hash_version INT NOT NULL DEFAULT 1;
CREATE INDEX IF NOT EXISTS idx_metric_catalog_version_state
    ON metric_catalog_version(state);

CREATE TABLE IF NOT EXISTS metric_catalog_entry (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    version_id BIGINT NOT NULL,
    metric_id VARCHAR(32) NOT NULL,
    dimension VARCHAR(8) NOT NULL,
    sub_dimension VARCHAR(128),
    data_source VARCHAR(256),
    implementation_method VARCHAR(256),
    collection VARCHAR(256),
    business_priority VARCHAR(16) NOT NULL,
    implementation_priority VARCHAR(16) NOT NULL,
    implementation_status VARCHAR(32) NOT NULL,
    display_name VARCHAR(256) NOT NULL,
    payload_json CLOB NOT NULL,
    CONSTRAINT uk_metric_catalog_entry UNIQUE(version_id, metric_id)
);
ALTER TABLE metric_catalog_entry ADD COLUMN IF NOT EXISTS implementation_method VARCHAR(256);
CREATE INDEX IF NOT EXISTS idx_metric_catalog_entry_filter
    ON metric_catalog_entry(version_id, dimension, implementation_status, business_priority);

CREATE TABLE IF NOT EXISTS metric_catalog_import_job (
    id VARCHAR(64) PRIMARY KEY,
    file_name VARCHAR(256) NOT NULL,
    file_sha256 VARCHAR(64) NOT NULL,
    base_version_id BIGINT NOT NULL,
    base_revision BIGINT NOT NULL,
    status VARCHAR(16) NOT NULL,
    normalized_payload_json CLOB NOT NULL,
    diff_json CLOB NOT NULL,
    validation_json CLOB NOT NULL,
    created_at TIMESTAMP NOT NULL,
    expires_at TIMESTAMP NOT NULL
);

-- ============================================================
-- ★ P3 新增：洞察命中的人工处置审计（设计 39 §6 第 4 步）
--   只记「操作留痕」，不触发任何自动执行或业务写入。
--   `event_id` 唯一 ⇒ 前端重试不会写出两条；`detected_at` 是命中点时刻，
--   处理时长 = 首次处置时刻 − detected_at，因此必须与操作同表存下来。
-- ============================================================

CREATE TABLE IF NOT EXISTS insight_finding_audit (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    event_id VARCHAR(64) NOT NULL UNIQUE,
    finding_id VARCHAR(96) NOT NULL,
    finding_kind VARCHAR(16) NOT NULL,
    metric_id VARCHAR(32),
    rule_id VARCHAR(64),
    snapshot_id VARCHAR(128),
    detected_at TIMESTAMP,
    action VARCHAR(24) NOT NULL,
    actor VARCHAR(64),
    note CLOB,
    occurred_at TIMESTAMP NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_ifa_finding ON insight_finding_audit(finding_id, occurred_at);
CREATE INDEX IF NOT EXISTS idx_ifa_time ON insight_finding_audit(occurred_at);

-- ============================================================
-- 用户登录与 RBAC 安全持久化（Task 1）
-- ============================================================

CREATE TABLE IF NOT EXISTS auth_user (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    username VARCHAR(64) NOT NULL,
    display_name VARCHAR(128) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    must_change_password BOOLEAN NOT NULL DEFAULT TRUE,
    failed_attempts INT NOT NULL DEFAULT 0,
    locked_until TIMESTAMP,
    last_login_at TIMESTAMP,
    password_changed_at TIMESTAMP NOT NULL,
    auth_version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL,
    updated_at TIMESTAMP NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uk_auth_user_username UNIQUE (username)
);
CREATE INDEX IF NOT EXISTS idx_auth_user_enabled ON auth_user(enabled);
CREATE INDEX IF NOT EXISTS idx_auth_user_locked_until ON auth_user(locked_until);

CREATE TABLE IF NOT EXISTS auth_role (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    code VARCHAR(64) NOT NULL,
    name VARCHAR(128) NOT NULL,
    description VARCHAR(512),
    system_role BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMP NOT NULL,
    updated_at TIMESTAMP NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uk_auth_role_code UNIQUE (code)
);

CREATE TABLE IF NOT EXISTS auth_permission (
    code VARCHAR(64) PRIMARY KEY,
    name VARCHAR(128) NOT NULL,
    permission_group VARCHAR(64) NOT NULL,
    description VARCHAR(512),
    display_order INT NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS idx_auth_permission_group_order
    ON auth_permission(permission_group, display_order);

CREATE TABLE IF NOT EXISTS auth_user_role (
    user_id BIGINT NOT NULL,
    role_id BIGINT NOT NULL,
    PRIMARY KEY (user_id, role_id),
    CONSTRAINT fk_auth_user_role_user FOREIGN KEY (user_id)
        REFERENCES auth_user(id) ON DELETE CASCADE,
    CONSTRAINT fk_auth_user_role_role FOREIGN KEY (role_id)
        REFERENCES auth_role(id) ON DELETE CASCADE
);
CREATE INDEX IF NOT EXISTS idx_auth_user_role_role ON auth_user_role(role_id);

CREATE TABLE IF NOT EXISTS auth_role_permission (
    role_id BIGINT NOT NULL,
    permission_code VARCHAR(64) NOT NULL,
    PRIMARY KEY (role_id, permission_code),
    CONSTRAINT fk_auth_role_permission_role FOREIGN KEY (role_id)
        REFERENCES auth_role(id) ON DELETE CASCADE,
    CONSTRAINT fk_auth_role_permission_permission FOREIGN KEY (permission_code)
        REFERENCES auth_permission(code) ON DELETE CASCADE
);
CREATE INDEX IF NOT EXISTS idx_auth_role_permission_permission
    ON auth_role_permission(permission_code);

CREATE TABLE IF NOT EXISTS security_audit_event (
    event_id VARCHAR(64) PRIMARY KEY,
    occurred_at TIMESTAMP NOT NULL,
    actor_user_id BIGINT,
    actor_username VARCHAR(64),
    action VARCHAR(64) NOT NULL,
    target_type VARCHAR(64),
    target_id VARCHAR(128),
    outcome VARCHAR(32) NOT NULL,
    request_id VARCHAR(128),
    client_ip VARCHAR(64),
    details_json CLOB,
    CONSTRAINT fk_security_audit_actor FOREIGN KEY (actor_user_id)
        REFERENCES auth_user(id) ON DELETE SET NULL
);
CREATE INDEX IF NOT EXISTS idx_security_audit_occurred_at
    ON security_audit_event(occurred_at);
CREATE INDEX IF NOT EXISTS idx_security_audit_actor
    ON security_audit_event(actor_user_id, occurred_at);

-- T0-a: multi-system identity, rejection ledger, graph topology, capacity columns.
-- Idempotent: safe to run twice (56 §I).

CREATE TABLE IF NOT EXISTS obs_system (
    system_key           VARCHAR(64)  NOT NULL,
    display_name         VARCHAR(128) NOT NULL,
    status               VARCHAR(16)  NOT NULL,
    mapping_profile      VARCHAR(64)  NOT NULL,
    upstream_system_code VARCHAR(64),
    resource_service_names CLOB       NOT NULL,
    deployment_environment VARCHAR(64),
    default_catalog_version VARCHAR(32),
    created_at           TIMESTAMP    NOT NULL,
    updated_at           TIMESTAMP    NOT NULL,
    PRIMARY KEY (system_key)
);
ALTER TABLE obs_system ADD COLUMN IF NOT EXISTS upstream_system_code VARCHAR(64);
CREATE UNIQUE INDEX IF NOT EXISTS uk_obs_system_upstream_code ON obs_system(upstream_system_code);

CREATE TABLE IF NOT EXISTS obs_system_producer (
    producer   VARCHAR(64) NOT NULL,
    system_key VARCHAR(64) NOT NULL,
    created_at TIMESTAMP   NOT NULL,
    CONSTRAINT uk_obs_system_producer UNIQUE (producer)
);
CREATE INDEX IF NOT EXISTS idx_obs_system_producer_sys ON obs_system_producer(system_key);

CREATE TABLE IF NOT EXISTS obs_metric_rejection (
    id                BIGINT AUTO_INCREMENT,
    system_key        VARCHAR(64)  NOT NULL,
    source_metric_name VARCHAR(192) NOT NULL,
    reason            VARCHAR(64)  NOT NULL,
    detail            VARCHAR(512),
    count_value       BIGINT       NOT NULL DEFAULT 0,
    first_seen_at     TIMESTAMP    NOT NULL,
    last_seen_at      TIMESTAMP    NOT NULL,
    sample_hash       VARCHAR(64),
    PRIMARY KEY (id),
    CONSTRAINT uk_obs_metric_rejection UNIQUE (system_key, source_metric_name, reason)
);
ALTER TABLE obs_metric_rejection ALTER COLUMN reason SET DATA TYPE VARCHAR(64);
CREATE INDEX IF NOT EXISTS idx_obs_metric_rejection_recent ON obs_metric_rejection(last_seen_at);

CREATE TABLE IF NOT EXISTS graph_topology (
    id               BIGINT AUTO_INCREMENT,
    system_key       VARCHAR(64)  NOT NULL,
    graph_id         VARCHAR(128) NOT NULL,
    topology_source  VARCHAR(32)  NOT NULL,
    definition_json  CLOB         NOT NULL,
    revision         BIGINT       NOT NULL,
    captured_at      TIMESTAMP    NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_graph_topology_revision UNIQUE (system_key, graph_id, revision)
);
ALTER TABLE graph_topology ADD COLUMN IF NOT EXISTS content_hash VARCHAR(64);
ALTER TABLE graph_topology ADD COLUMN IF NOT EXISTS dify_workflow_version VARCHAR(64);
ALTER TABLE graph_topology ADD COLUMN IF NOT EXISTS dify_node_types_json CLOB;
CREATE UNIQUE INDEX IF NOT EXISTS uk_graph_topology_content
    ON graph_topology(system_key, graph_id, content_hash);

CREATE TABLE IF NOT EXISTS graph_run_binding (
    id                     BIGINT AUTO_INCREMENT,
    system_key             VARCHAR(64)  NOT NULL,
    graph_id               VARCHAR(128) NOT NULL,
    run_id                 VARCHAR(128) NOT NULL,
    content_hash           VARCHAR(64)  NOT NULL,
    revision               BIGINT       NOT NULL,
    dify_workflow_version  VARCHAR(64),
    finished_at            TIMESTAMP,
    total_steps            INT,
    PRIMARY KEY (id),
    CONSTRAINT uk_graph_run_binding UNIQUE (system_key, run_id)
);

ALTER TABLE graph_run_binding ADD COLUMN IF NOT EXISTS source_status VARCHAR(32);
ALTER TABLE graph_run_binding ADD COLUMN IF NOT EXISTS dify_tenant VARCHAR(36);
ALTER TABLE graph_run_binding ADD COLUMN IF NOT EXISTS dify_app VARCHAR(36);
ALTER TABLE graph_run_binding ADD COLUMN IF NOT EXISTS dify_release VARCHAR(36);
CREATE INDEX IF NOT EXISTS idx_graph_run_dify_domain ON graph_run_binding(system_key,dify_tenant,dify_app,dify_release);
ALTER TABLE spans ADD COLUMN IF NOT EXISTS dify_native_registration VARCHAR(64);
CREATE INDEX IF NOT EXISTS idx_spans_native_candidates ON spans(system_key,dify_native_registration,start_time,trace_id);

CREATE TABLE IF NOT EXISTS graph_run_execution (
    id                    BIGINT AUTO_INCREMENT,
    system_key            VARCHAR(64)  NOT NULL,
    run_id                VARCHAR(128) NOT NULL,
    execution_id          VARCHAR(128) NOT NULL,
    node_id               VARCHAR(128) NOT NULL,
    predecessor_node_id   VARCHAR(128),
    step_index            INT,
    PRIMARY KEY (id),
    CONSTRAINT uk_graph_run_execution UNIQUE (system_key, run_id, execution_id)
);
CREATE INDEX IF NOT EXISTS idx_graph_execution_dify_lookup ON graph_run_execution(system_key,execution_id,run_id);

-- Only pre-tenant databases need the historical backfill. Never retain a write default.
ALTER TABLE metric_fact ADD COLUMN IF NOT EXISTS system_key VARCHAR(64) NOT NULL DEFAULT 'mbank-demo';
ALTER TABLE metric_fact ALTER COLUMN system_key DROP DEFAULT;
ALTER TABLE metrics_agg ADD COLUMN IF NOT EXISTS system_key VARCHAR(64) NOT NULL DEFAULT 'mbank-demo';
ALTER TABLE metrics_agg ALTER COLUMN system_key DROP DEFAULT;
ALTER TABLE spans ADD COLUMN IF NOT EXISTS system_key VARCHAR(64) NOT NULL DEFAULT 'mbank-demo';
ALTER TABLE spans ALTER COLUMN system_key DROP DEFAULT;
ALTER TABLE logs ADD COLUMN IF NOT EXISTS system_key VARCHAR(64) NOT NULL DEFAULT 'mbank-demo';
ALTER TABLE logs ALTER COLUMN system_key DROP DEFAULT;
ALTER TABLE sessions ADD COLUMN IF NOT EXISTS system_key VARCHAR(64) NOT NULL DEFAULT 'mbank-demo';
ALTER TABLE sessions ALTER COLUMN system_key DROP DEFAULT;
ALTER TABLE session_turns ADD COLUMN IF NOT EXISTS system_key VARCHAR(64) NOT NULL DEFAULT 'mbank-demo';
ALTER TABLE session_turns ALTER COLUMN system_key DROP DEFAULT;
ALTER TABLE session_event_inbox ADD COLUMN IF NOT EXISTS system_key VARCHAR(64) NOT NULL DEFAULT 'mbank-demo';
ALTER TABLE session_event_inbox ALTER COLUMN system_key DROP DEFAULT;
ALTER TABLE session_fact_events ADD COLUMN IF NOT EXISTS system_key VARCHAR(64) NOT NULL DEFAULT 'mbank-demo';
ALTER TABLE session_fact_events ALTER COLUMN system_key DROP DEFAULT;
ALTER TABLE session_event_quarantine ADD COLUMN IF NOT EXISTS system_key VARCHAR(64) NOT NULL DEFAULT 'mbank-demo';
ALTER TABLE session_event_quarantine ALTER COLUMN system_key DROP DEFAULT;
ALTER TABLE business_events ALTER COLUMN system_key DROP DEFAULT;
ALTER TABLE agent_performance ADD COLUMN IF NOT EXISTS system_key VARCHAR(64) NOT NULL DEFAULT 'mbank-demo';
ALTER TABLE agent_performance ALTER COLUMN system_key DROP DEFAULT;

-- 20260930 §N.1.1: a session is identified by (system_key, producer, session_id); a unique index on the
-- bare session_id would collapse same-id sessions coming from different systems into one row.
ALTER TABLE sessions ADD COLUMN IF NOT EXISTS producer VARCHAR(64) NOT NULL DEFAULT 'unknown';
ALTER TABLE session_turns ADD COLUMN IF NOT EXISTS producer VARCHAR(64) NOT NULL DEFAULT 'unknown';
ALTER TABLE reliable_fact_outbox ADD COLUMN IF NOT EXISTS system_key VARCHAR(64) NOT NULL DEFAULT 'mbank-demo';
ALTER TABLE reliable_fact_outbox ALTER COLUMN system_key DROP DEFAULT;
DROP INDEX IF EXISTS idx_sessions_sid;
CREATE UNIQUE INDEX IF NOT EXISTS uk_sessions_identity ON sessions(system_key, producer, session_id);
CREATE UNIQUE INDEX IF NOT EXISTS uk_turns_session_identity ON session_turns(system_key, producer, session_id, turn_id);

-- 20260930 §N.2.1: server-side system scope. An account with no row here sees nothing at all,
-- which is why query paths must never fall back to "all systems" when systemKey is absent.
CREATE TABLE IF NOT EXISTS obs_user_system_scope (
    id BIGINT AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    system_key VARCHAR(64) NOT NULL,
    granted_by VARCHAR(64),
    created_at TIMESTAMP NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_user_system_scope UNIQUE (user_id, system_key)
);
CREATE INDEX IF NOT EXISTS idx_user_system_scope_user ON obs_user_system_scope(user_id);
ALTER TABLE token_cost ADD COLUMN IF NOT EXISTS system_key VARCHAR(64) NOT NULL DEFAULT 'mbank-demo';
ALTER TABLE token_cost ALTER COLUMN system_key DROP DEFAULT;
ALTER TABLE tool_calls ADD COLUMN IF NOT EXISTS system_key VARCHAR(64) NOT NULL DEFAULT 'mbank-demo';
ALTER TABLE tool_calls ALTER COLUMN system_key DROP DEFAULT;
ALTER TABLE alert_events ALTER COLUMN system_key DROP DEFAULT;
-- B1-R03：洞察审计范围元数据（服务端计算，客户端不可自授）。
-- system_key 仅在单域（scope_kind=SYSTEM 或 applied 集合恰为 1 个系统）时填值，
-- 集合场景必须为 NULL，不得冒充单域身份；旧行缺范围 ⇒ scope_kind 为 NULL ⇒ UNKNOWN。
ALTER TABLE insight_finding_audit ADD COLUMN IF NOT EXISTS system_key VARCHAR(64);
ALTER TABLE insight_finding_audit ADD COLUMN IF NOT EXISTS scope_kind VARCHAR(32);
ALTER TABLE insight_finding_audit ADD COLUMN IF NOT EXISTS applied_systems_json CLOB;
ALTER TABLE insight_finding_audit ADD COLUMN IF NOT EXISTS scope_fingerprint VARCHAR(64);
ALTER TABLE insight_finding_audit ADD COLUMN IF NOT EXISTS authorization_version VARCHAR(64);
-- 旧库曾把 system_key 建成 NOT NULL DEFAULT 'mbank-demo'：集合场景无法存 NULL，
-- 会把授权集合冒充成 mbank-demo 单域 —— 这里统一放宽为可空（H2 2.x 语法）。
ALTER TABLE insight_finding_audit ALTER COLUMN system_key SET NULL;
ALTER TABLE insight_finding_audit ALTER COLUMN system_key DROP DEFAULT;
-- Display configuration is a global singleton, never a tenant fact.
ALTER TABLE display_config ADD COLUMN IF NOT EXISTS system_key VARCHAR(64);
ALTER TABLE display_config ALTER COLUMN system_key SET NULL;
ALTER TABLE display_config ALTER COLUMN system_key DROP DEFAULT;

ALTER TABLE metric_fact DROP CONSTRAINT IF EXISTS uk_metric_fact_fingerprint;
ALTER TABLE metric_fact ADD CONSTRAINT IF NOT EXISTS uk_metric_fact_identity UNIQUE (system_key, fingerprint);

DROP INDEX IF EXISTS idx_metric_fact_query;
CREATE INDEX IF NOT EXISTS idx_metric_fact_query
    ON metric_fact(system_key, metric_id, agg_window, window_end);
CREATE INDEX IF NOT EXISTS idx_metric_fact_window
    ON metric_fact(metric_id, system_key, window_end);
DROP INDEX IF EXISTS idx_metrics_name_ts;
CREATE INDEX IF NOT EXISTS idx_metrics_name_ts
    ON metrics_agg(system_key, metric_name, "timestamp");
CREATE INDEX IF NOT EXISTS idx_spans_system_trace ON spans(system_key, trace_id);
CREATE INDEX IF NOT EXISTS idx_spans_system_time ON spans(system_key, start_time);
-- Query-only projection. NULL historical rows retain the legacy classifier until bounded backfill.
ALTER TABLE spans ADD COLUMN IF NOT EXISTS business_candidate_v1 BOOLEAN;
CREATE INDEX IF NOT EXISTS idx_spans_system_candidate_time_trace
    ON spans(system_key, business_candidate_v1, start_time, trace_id);
-- With a multi-system IN range, a system-leading index still visits false candidates
-- between system bounds. Equality on the leading candidate column avoids that scan.
CREATE INDEX IF NOT EXISTS idx_spans_candidate_system_time_trace
    ON spans(business_candidate_v1, system_key, start_time, trace_id);

-- spans.attributes 新库直接 CLOB；旧库升级由 SchemaInitializer 检查类型后执行一次。
ALTER TABLE spans ADD COLUMN IF NOT EXISTS io_prompt_masked CLOB;
ALTER TABLE spans ADD COLUMN IF NOT EXISTS io_response_masked CLOB;
ALTER TABLE spans ADD COLUMN IF NOT EXISTS graph_node_input CLOB;
ALTER TABLE spans ADD COLUMN IF NOT EXISTS graph_node_output CLOB;

-- Studio Phase-2 read projection. The remote Studio database remains read-only; the canonical
-- masked projection, source cursor, mode disposition, and quarantine lifecycle live locally.
CREATE TABLE IF NOT EXISTS studio_ingest_cursor (
    source_instance VARCHAR(128) NOT NULL,
    source_row_id BIGINT NOT NULL,
    updated_at TIMESTAMP NOT NULL,
    PRIMARY KEY (source_instance)
);
CREATE TABLE IF NOT EXISTS studio_trace_projection (
    source_instance VARCHAR(128) NOT NULL,
    source_row_id BIGINT NOT NULL,
    trace_id VARCHAR(128) NOT NULL,
    projection_sha256 CHAR(64) NOT NULL,
    projection_json CLOB NOT NULL,
    projected_at TIMESTAMP NOT NULL,
    PRIMARY KEY (source_instance, source_row_id)
);
CREATE INDEX IF NOT EXISTS idx_studio_projection_trace
    ON studio_trace_projection(source_instance, trace_id);
CREATE TABLE IF NOT EXISTS studio_trace_disposition (
    source_instance VARCHAR(128) NOT NULL,
    source_row_id BIGINT NOT NULL,
    status VARCHAR(32) NOT NULL,
    recorded_at TIMESTAMP NOT NULL,
    PRIMARY KEY (source_instance, source_row_id)
);
CREATE TABLE IF NOT EXISTS studio_trace_quarantine (
    source_instance VARCHAR(128) NOT NULL,
    source_row_id BIGINT NOT NULL,
    trace_id VARCHAR(128),
    reason VARCHAR(96) NOT NULL,
    status VARCHAR(24) NOT NULL,
    attempt_count INT NOT NULL,
    first_seen_at TIMESTAMP NOT NULL,
    last_seen_at TIMESTAMP NOT NULL,
    PRIMARY KEY (source_instance, source_row_id)
);
CREATE INDEX IF NOT EXISTS idx_studio_quarantine_open
    ON studio_trace_quarantine(status, last_seen_at);

-- Raw identity failures stay outside ordinary observations; payload is governed before INSERT.
CREATE TABLE IF NOT EXISTS observation_identity_quarantine (
    identity_key CHAR(64) PRIMARY KEY,
    system_key VARCHAR(64) NOT NULL,
    producer VARCHAR(64) NOT NULL,
    signal VARCHAR(16) NOT NULL,
    source_schema VARCHAR(64),
    producer_flavor VARCHAR(64),
    service_language VARCHAR(32),
    reason_code VARCHAR(64) NOT NULL,
    payload_digest CHAR(64) NOT NULL,
    payload_json CLOB NOT NULL,
    masking_policy_version VARCHAR(64) NOT NULL,
    received_at TIMESTAMP NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_identity_quarantine_system_time
    ON observation_identity_quarantine(system_key, received_at);

-- Only validated finite event types are stored; no client identity or raw payload.
-- This table is diagnostics, never business facts, grants, Replay or funnel input.
CREATE TABLE IF NOT EXISTS public_business_event_quarantine (
    event_type VARCHAR(64) PRIMARY KEY,
    reason VARCHAR(32) NOT NULL,
    count_value BIGINT NOT NULL,
    first_seen_at TIMESTAMP NOT NULL,
    last_seen_at TIMESTAMP NOT NULL
);

-- 会话回放全量/时间范围分页与批量轮次查询复合索引（消除全表扫与 N+1）
CREATE INDEX IF NOT EXISTS idx_sessions_system_end_start
    ON sessions(system_key, end_time, start_time);
CREATE INDEX IF NOT EXISTS idx_turns_system_sid
    ON session_turns(system_key, session_id);

-- 指标自然日预聚合表（T-1 及更早历史自然日，加速 30d/90d 周期复盘查询；存合并直方图桶以精确计算分位）
CREATE TABLE IF NOT EXISTS metric_daily_rollup (
    id BIGINT AUTO_INCREMENT,
    rollup_key VARCHAR(64) NOT NULL,
    system_key VARCHAR(64) NOT NULL,
    metric_id VARCHAR(32) NOT NULL,
    canonical_name VARCHAR(192) NOT NULL,
    day_start TIMESTAMP NOT NULL,
    day_end TIMESTAMP NOT NULL,
    instrument_type VARCHAR(32) NOT NULL,
    tags_json CLOB,
    metric_value DOUBLE,
    sample_count DOUBLE,
    sample_sum DOUBLE,
    p50 DOUBLE,
    p95 DOUBLE,
    p99 DOUBLE,
    bucket_counts_json CLOB,
    explicit_bounds_json CLOB,
    status VARCHAR(32) NOT NULL,
    latest_observed_at TIMESTAMP NOT NULL,
    rolled_up_at TIMESTAMP NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_metric_daily_rollup_key UNIQUE (rollup_key)
);
CREATE INDEX IF NOT EXISTS idx_metric_daily_rollup_query
    ON metric_daily_rollup(metric_id, system_key, day_end);

-- ============================================================
-- Topic 87 P1: Paired multi-system authorization & migration tables
-- ============================================================
CREATE TABLE IF NOT EXISTS obs_role_system_scope (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    role_id BIGINT NOT NULL,
    system_key VARCHAR(64) NOT NULL,
    granted_by VARCHAR(64),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_obs_role_system_scope UNIQUE (role_id, system_key),
    CONSTRAINT fk_obs_role_system_scope_role FOREIGN KEY (role_id)
        REFERENCES auth_role(id) ON DELETE CASCADE
);
CREATE INDEX IF NOT EXISTS idx_obs_role_system_scope_role
    ON obs_role_system_scope(role_id);

CREATE TABLE IF NOT EXISTS obs_user_scope_pair (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    system_key VARCHAR(64) NOT NULL,
    permission_code VARCHAR(64) NOT NULL,
    source_kind VARCHAR(32) NOT NULL,
    source_id VARCHAR(128) NOT NULL,
    source_role_id BIGINT NOT NULL DEFAULT 0,
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    granted_by VARCHAR(64),
    approval_ref VARCHAR(128),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    revoked_at TIMESTAMP NULL,
    revoked_revision BIGINT NULL,
    CONSTRAINT uk_obs_user_scope_pair UNIQUE (user_id, system_key, permission_code, source_kind, source_id, source_role_id),
    CONSTRAINT fk_obs_user_scope_pair_user FOREIGN KEY (user_id)
        REFERENCES auth_user(id) ON DELETE CASCADE
);
CREATE INDEX IF NOT EXISTS idx_obs_user_scope_pair_user_status
    ON obs_user_scope_pair(user_id, status);
CREATE INDEX IF NOT EXISTS idx_obs_user_scope_pair_source
    ON obs_user_scope_pair(source_kind, source_id);

CREATE TABLE IF NOT EXISTS obs_access_revision (
    scope_key VARCHAR(64) PRIMARY KEY,
    revision BIGINT NOT NULL DEFAULT 1,
    catalog_version VARCHAR(64),
    rollup_revision BIGINT NOT NULL DEFAULT 1,
    updated_by VARCHAR(64),
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS obs_access_migration (
    batch_id VARCHAR(64) PRIMARY KEY,
    status VARCHAR(32) NOT NULL,
    source_watermark BIGINT NOT NULL DEFAULT 0,
    baseline_digest VARCHAR(128),
    added_count INT NOT NULL DEFAULT 0,
    lost_count INT NOT NULL DEFAULT 0,
    detail_json CLOB,
    started_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    completed_at TIMESTAMP NULL
);

CREATE TABLE IF NOT EXISTS obs_access_preview (
    preview_id VARCHAR(64) PRIMARY KEY,
    actor_user_id BIGINT NOT NULL,
    target_type VARCHAR(32) NOT NULL,
    target_id VARCHAR(64) NOT NULL,
    expected_revision BIGINT NOT NULL,
    member_digest VARCHAR(128) NOT NULL,
    payload_hash VARCHAR(128) NOT NULL,
    payload_json CLOB NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at TIMESTAMP NOT NULL
);

CREATE TABLE IF NOT EXISTS obs_access_idempotency (
    request_id VARCHAR(128) PRIMARY KEY,
    actor_user_id BIGINT NOT NULL,
    operation VARCHAR(64) NOT NULL,
    target_id VARCHAR(64) NOT NULL,
    payload_hash VARCHAR(128) NOT NULL,
    response_json CLOB NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS obs_access_historical_adjudication (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    pair_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    permission_code VARCHAR(64) NOT NULL,
    system_key VARCHAR(64) NOT NULL,
    source_id VARCHAR(128) NOT NULL,
    detected_classification VARCHAR(64) NOT NULL,
    detected_reason VARCHAR(128) NOT NULL,
    evidence_json TEXT,
    status VARCHAR(32) NOT NULL,
    resolution_note VARCHAR(256),
    resolved_by VARCHAR(64),
    resolved_at TIMESTAMP,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL,
    updated_at TIMESTAMP NOT NULL,
    CONSTRAINT uk_obs_hist_adj_pair UNIQUE (pair_id)
);
CREATE INDEX IF NOT EXISTS idx_obs_hist_adj_status
    ON obs_access_historical_adjudication(status);

-- ============================================================
-- Topic 87 P4: Dashboard multi-template lifecycle, bindings & system capabilities
-- ============================================================
CREATE TABLE IF NOT EXISTS obs_dashboard_template (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    code VARCHAR(64) NOT NULL,
    name_zh VARCHAR(128) NOT NULL,
    name_en VARCHAR(128) NOT NULL,
    description_zh VARCHAR(512),
    description_en VARCHAR(512),
    status VARCHAR(16) NOT NULL DEFAULT 'DRAFT',
    system_default BOOLEAN NOT NULL DEFAULT FALSE,
    required_capabilities_json CLOB,
    draft_payload_json CLOB NOT NULL,
    draft_revision BIGINT NOT NULL DEFAULT 1,
    published_version INT NOT NULL DEFAULT 0,
    version BIGINT NOT NULL DEFAULT 0,
    created_by VARCHAR(64),
    updated_by VARCHAR(64),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_obs_dashboard_template_code UNIQUE (code)
);
CREATE INDEX IF NOT EXISTS idx_obs_dashboard_template_status
    ON obs_dashboard_template(status);

CREATE TABLE IF NOT EXISTS obs_dashboard_template_version (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    template_id BIGINT NOT NULL,
    version_no INT NOT NULL,
    payload_json CLOB NOT NULL,
    catalog_version VARCHAR(64),
    capability_signature VARCHAR(128),
    preview_summary_json CLOB,
    published_by VARCHAR(64),
    published_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_obs_dashboard_template_version UNIQUE (template_id, version_no),
    CONSTRAINT fk_obs_dashboard_template_version_tpl FOREIGN KEY (template_id)
        REFERENCES obs_dashboard_template(id) ON DELETE CASCADE
);
CREATE INDEX IF NOT EXISTS idx_obs_dashboard_template_ver_tpl
    ON obs_dashboard_template_version(template_id, version_no);

CREATE TABLE IF NOT EXISTS obs_role_dashboard_binding (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    role_id BIGINT NOT NULL,
    template_id BIGINT NOT NULL,
    priority INT NOT NULL DEFAULT 0,
    version BIGINT NOT NULL DEFAULT 0,
    updated_by VARCHAR(64),
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_obs_role_dashboard_binding_role UNIQUE (role_id),
    CONSTRAINT fk_obs_role_dashboard_binding_role FOREIGN KEY (role_id)
        REFERENCES auth_role(id) ON DELETE CASCADE,
    CONSTRAINT fk_obs_role_dashboard_binding_tpl FOREIGN KEY (template_id)
        REFERENCES obs_dashboard_template(id)
);
CREATE INDEX IF NOT EXISTS idx_obs_role_dashboard_binding_tpl
    ON obs_role_dashboard_binding(template_id);

CREATE TABLE IF NOT EXISTS obs_user_dashboard_binding (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    template_id BIGINT NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    updated_by VARCHAR(64),
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_obs_user_dashboard_binding_user UNIQUE (user_id),
    CONSTRAINT fk_obs_user_dashboard_binding_user FOREIGN KEY (user_id)
        REFERENCES auth_user(id) ON DELETE CASCADE,
    CONSTRAINT fk_obs_user_dashboard_binding_tpl FOREIGN KEY (template_id)
        REFERENCES obs_dashboard_template(id)
);
CREATE INDEX IF NOT EXISTS idx_obs_user_dashboard_binding_tpl
    ON obs_user_dashboard_binding(template_id);

CREATE TABLE IF NOT EXISTS obs_system_capability (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    system_key VARCHAR(64) NOT NULL,
    capability_code VARCHAR(128) NOT NULL,
    capability_version VARCHAR(32) NOT NULL DEFAULT '1.0',
    support_status VARCHAR(24) NOT NULL DEFAULT 'SUPPORTED',
    evidence_ref VARCHAR(256),
    effective_from TIMESTAMP NULL,
    effective_to TIMESTAMP NULL,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_obs_system_capability UNIQUE (system_key, capability_code, capability_version)
);
CREATE INDEX IF NOT EXISTS idx_obs_system_capability_sys
    ON obs_system_capability(system_key);
CREATE INDEX IF NOT EXISTS idx_obs_system_capability_code
    ON obs_system_capability(capability_code);

CREATE TABLE IF NOT EXISTS obs_dashboard_template_preview (
    preview_id VARCHAR(64) PRIMARY KEY,
    actor_user_id BIGINT NOT NULL,
    template_id BIGINT NOT NULL,
    draft_revision BIGINT NOT NULL,
    catalog_version VARCHAR(64),
    capability_signature VARCHAR(128),
    access_revision BIGINT NOT NULL,
    payload_hash VARCHAR(128) NOT NULL,
    summary_json CLOB NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at TIMESTAMP NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_obs_dashboard_template_preview_tpl
    ON obs_dashboard_template_preview(template_id);
