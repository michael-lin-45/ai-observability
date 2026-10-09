-- Idempotent registration for the packaged JiuwenSwarm.exe telemetry service name.
INSERT INTO obs_system (system_key, display_name, status, mapping_profile, resource_service_names, deployment_environment, created_at, updated_at)
SELECT 'jiuwenswarm-desktop', 'JiuwenSwarm desktop', 'ACTIVE', 'openjiuwen-v1', '["jiuwenswarm-desktop"]', 'local-acceptance', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
WHERE NOT EXISTS (SELECT 1 FROM obs_system WHERE system_key = 'jiuwenswarm-desktop');

INSERT INTO obs_system_producer (producer, system_key, created_at)
SELECT 'jiuwenswarm-desktop', 'jiuwenswarm-desktop', CURRENT_TIMESTAMP
WHERE NOT EXISTS (SELECT 1 FROM obs_system_producer WHERE producer = 'jiuwenswarm-desktop');
