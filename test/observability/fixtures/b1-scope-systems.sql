-- Task6 clean-library systems. Idempotent. Does not overwrite an existing producer mapping.
INSERT INTO obs_system (system_key, display_name, status, mapping_profile, resource_service_names, deployment_environment, created_at, updated_at)
SELECT 'scope-a', 'Scope A', 'ACTIVE', 'legacy-default-v1', '["b1-platform-otel-a"]', 'task6', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
WHERE NOT EXISTS (SELECT 1 FROM obs_system WHERE system_key = 'scope-a');

INSERT INTO obs_system (system_key, display_name, status, mapping_profile, resource_service_names, deployment_environment, created_at, updated_at)
SELECT 'scope-b', 'Scope B', 'ACTIVE', 'legacy-default-v1', '["b1-platform-otel-b"]', 'task6', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
WHERE NOT EXISTS (SELECT 1 FROM obs_system WHERE system_key = 'scope-b');

INSERT INTO obs_system_producer (producer, system_key, created_at)
SELECT 'producer-p', 'scope-a', CURRENT_TIMESTAMP
WHERE NOT EXISTS (SELECT 1 FROM obs_system_producer WHERE producer = 'producer-p');

INSERT INTO obs_system_producer (producer, system_key, created_at)
SELECT 'producer-q', 'scope-a', CURRENT_TIMESTAMP
WHERE NOT EXISTS (SELECT 1 FROM obs_system_producer WHERE producer = 'producer-q');

INSERT INTO obs_system_producer (producer, system_key, created_at)
SELECT 'producer-r', 'scope-b', CURRENT_TIMESTAMP
WHERE NOT EXISTS (SELECT 1 FROM obs_system_producer WHERE producer = 'producer-r');
