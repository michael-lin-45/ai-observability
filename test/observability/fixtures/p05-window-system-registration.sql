-- P05 窗口新库的载体系统/生产者登记（幂等）。
-- 依据 docs/tests/observability/Jiuwen-Java高码-1027批次验收报告与手工验证指导.md：
-- 新库必须先登记 system 与 producer，否则会话事件 ingest 返回 400 REGISTERED_OWNER_REQUIRED，
-- OTLP 侧同样无法归属，四信号恒为空。
-- 该库由 backend 启动时按 schema.sql 建表；本文件在建表之后、backend 启动之前执行。

-- resource_service_names 的第四个名字 mobile-bank-jiuwen-java-workflow 是本方 adapter
-- （adapter/workflow-bank，`WorkflowBankApplication.PRODUCER`）实际发出的 OTLP
-- 资源属性 service.name。不登记它，该载体所有 span 在入库时 system_key 会落成
-- UNKNOWN（SystemResolver.resolveResource 的成员判定全部 miss），平台按授权系统集
-- 过滤后 Trace 列表恒空、详查 404。依据：p05-platform-layer-r6-20261108。
INSERT INTO obs_system
    (system_key, display_name, status, mapping_profile, resource_service_names,
     deployment_environment, default_catalog_version, created_at, updated_at)
SELECT 'mobile-bank-jiuwen-java', 'Jiuwen Java 高码银行载体', 'ACTIVE', 'openjiuwen-v1',
        '["balance-agent","intent-bank-router","transfer-agent","mobile-bank-jiuwen-java-workflow"]', 'local-acceptance', NULL,
        CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
WHERE NOT EXISTS (SELECT 1 FROM obs_system WHERE system_key = 'mobile-bank-jiuwen-java');

INSERT INTO obs_system_producer (producer, system_key, created_at)
SELECT 'mobile-bank-jiuwen-java-workflow', 'mobile-bank-jiuwen-java', CURRENT_TIMESTAMP
WHERE NOT EXISTS (SELECT 1 FROM obs_system_producer WHERE producer = 'mobile-bank-jiuwen-java-workflow');

INSERT INTO obs_system_producer (producer, system_key, created_at)
SELECT 'mobile-bank-jiuwen-java-e2e', 'mobile-bank-jiuwen-java', CURRENT_TIMESTAMP
WHERE NOT EXISTS (SELECT 1 FROM obs_system_producer WHERE producer = 'mobile-bank-jiuwen-java-e2e');
