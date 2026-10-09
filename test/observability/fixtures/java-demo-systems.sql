-- Idempotent registration for the Java high-code demo SessionEvent producer.
INSERT INTO obs_system (system_key, display_name, status, mapping_profile, resource_service_names, deployment_environment, created_at, updated_at)
SELECT 'java-jiuwen', 'Java Jiuwen local demo', 'ACTIVE', 'openjiuwen-v1', '["java-jiuwen-e2e"]', 'local-acceptance', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
WHERE NOT EXISTS (SELECT 1 FROM obs_system WHERE system_key = 'java-jiuwen');

INSERT INTO obs_system_producer (producer, system_key, created_at)
SELECT 'java-jiuwen-e2e', 'java-jiuwen', CURRENT_TIMESTAMP
WHERE NOT EXISTS (SELECT 1 FROM obs_system_producer WHERE producer = 'java-jiuwen-e2e');
