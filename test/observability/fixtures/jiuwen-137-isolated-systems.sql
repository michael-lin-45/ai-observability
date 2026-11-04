-- 137 isolated, newly created H2 only. Metadata registration, never fact replay.
-- Six aliases were verified from the frozen native-03 JVM command lines.
-- Preflight must reject any existing system or producer row; never overwrite.
INSERT INTO obs_system
    (system_key, display_name, status, mapping_profile, resource_service_names,
     deployment_environment, created_at, updated_at)
SELECT 'mobile-bank-jiuwen-java', 'Jiuwen Java bank acceptance carrier',
       'ACTIVE', 'openjiuwen-v1',
       '["intent-bank-router","balance-agent","transfer-agent","wealth-advisor-agent","wealth-purchase-agent","general-assistant-agent"]',
       'local-acceptance', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
WHERE NOT EXISTS (SELECT 1 FROM obs_system WHERE system_key = 'mobile-bank-jiuwen-java')
  AND NOT EXISTS (SELECT 1 FROM obs_system_producer WHERE producer = 'mobile-bank-jiuwen-java-e2e');

INSERT INTO obs_system_producer (producer, system_key, created_at)
SELECT 'mobile-bank-jiuwen-java-e2e', 'mobile-bank-jiuwen-java', CURRENT_TIMESTAMP
WHERE EXISTS (SELECT 1 FROM obs_system WHERE system_key = 'mobile-bank-jiuwen-java' AND status = 'ACTIVE')
  AND NOT EXISTS (SELECT 1 FROM obs_system_producer WHERE producer = 'mobile-bank-jiuwen-java-e2e');
