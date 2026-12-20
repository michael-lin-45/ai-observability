-- 1022 §5.1：默认种子只创建缺失记录，已存在的配置归管理者所有。
-- 旧实现是覆盖式 MERGE ... KEY(system_key)，每次启动都会把管理者改过的
-- resource_service_names / display_name / mapping_profile / deployment_environment / status 冲回基线。
-- 升级不再靠"启动即重置"，改由显式、可审计的版本迁移（mbank-resource-alias-20261022-v1）完成。
INSERT INTO obs_system
    (system_key, display_name, status, mapping_profile, resource_service_names,
     deployment_environment, default_catalog_version, created_at, updated_at)
SELECT 'mbank-demo', '手机银行助手 Demo', 'ACTIVE', 'legacy-default-v1',
       '["mobile-ai-bank-agent","mobile-bank-demo","mobile-ai-demo"]', 'demo', NULL,
       CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
FROM (VALUES (1)) AS seed(one)
WHERE NOT EXISTS (SELECT 1 FROM obs_system WHERE system_key = 'mbank-demo');

INSERT INTO obs_system
    (system_key, display_name, status, mapping_profile, resource_service_names,
     deployment_environment, default_catalog_version, created_at, updated_at)
SELECT 'jiuwenclaw', 'openJiuwen 高码', 'ACTIVE', 'openjiuwen-v1',
        '["jiuwenclaw"]', NULL, NULL,
        CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
WHERE NOT EXISTS (SELECT 1 FROM obs_system WHERE system_key = 'jiuwenclaw');

INSERT INTO obs_system_producer (producer, system_key, created_at)
SELECT 'jiuwenclaw', 'jiuwenclaw', CURRENT_TIMESTAMP
WHERE NOT EXISTS (SELECT 1 FROM obs_system_producer WHERE producer = 'jiuwenclaw');

INSERT INTO obs_system_producer (producer, system_key, created_at)
SELECT 'jiuwenswarm-mobile-bank-agent', 'jiuwenclaw', CURRENT_TIMESTAMP
WHERE NOT EXISTS (SELECT 1 FROM obs_system_producer WHERE producer = 'jiuwenswarm-mobile-bank-agent');

INSERT INTO obs_system
    (system_key, display_name, status, mapping_profile, resource_service_names,
     deployment_environment, default_catalog_version, created_at, updated_at)
SELECT 'credit-mall-lc', '积分商城 LangGraph', 'ACTIVE', 'langchain-v1',
        '["credit-mall-lc-agent"]', 'credit-mall', NULL,
        CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
WHERE NOT EXISTS (SELECT 1 FROM obs_system WHERE system_key = 'credit-mall-lc');

INSERT INTO obs_system_producer (producer, system_key, created_at)
SELECT 'credit-mall-lc-agent', 'credit-mall-lc', CURRENT_TIMESTAMP
WHERE NOT EXISTS (SELECT 1 FROM obs_system_producer WHERE producer = 'credit-mall-lc-agent');

-- Keep the high-code Java bank carrier registered in the opt-in demo directory.
-- The carrier's source-level SYSTEM_KEY is fixed to this same value; service aliases
-- resolve OTLP resources, while producer rows resolve workflow/session ownership.
INSERT INTO obs_system
    (system_key, display_name, status, mapping_profile, resource_service_names,
     deployment_environment, default_catalog_version, created_at, updated_at)
SELECT 'mobile-bank-jiuwen-java', 'Jiuwen Java 高码银行载体', 'ACTIVE', 'openjiuwen-v1',
       '["balance-agent","intent-bank-router","transfer-agent","mobile-bank-jiuwen-java-workflow"]',
       'local-acceptance', NULL, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
WHERE NOT EXISTS (SELECT 1 FROM obs_system WHERE system_key = 'mobile-bank-jiuwen-java');

-- Upgrade only the known three-name baseline; keep operator-owned directory values intact.
UPDATE obs_system
SET resource_service_names = '["balance-agent","intent-bank-router","transfer-agent","mobile-bank-jiuwen-java-workflow"]',
    updated_at = CURRENT_TIMESTAMP
WHERE system_key = 'mobile-bank-jiuwen-java'
  AND resource_service_names = '["balance-agent","intent-bank-router","transfer-agent"]';

INSERT INTO obs_system_producer (producer, system_key, created_at)
SELECT 'mobile-bank-jiuwen-java-workflow', 'mobile-bank-jiuwen-java', CURRENT_TIMESTAMP
WHERE NOT EXISTS (SELECT 1 FROM obs_system_producer WHERE producer = 'mobile-bank-jiuwen-java-workflow');

INSERT INTO obs_system_producer (producer, system_key, created_at)
SELECT 'mobile-bank-jiuwen-java-e2e', 'mobile-bank-jiuwen-java', CURRENT_TIMESTAMP
WHERE NOT EXISTS (SELECT 1 FROM obs_system_producer WHERE producer = 'mobile-bank-jiuwen-java-e2e');
