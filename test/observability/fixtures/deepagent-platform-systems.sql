-- DeepAgent hosted Trace/Replay system registration for one fresh isolated H2 run.
-- The runner verifies the mapping after application startup and never applies this to shared data.
INSERT INTO obs_system (system_key, display_name, status, mapping_profile, resource_service_names,
                        deployment_environment, created_at, updated_at)
SELECT 'deepagent-e2e', 'DeepAgent isolated E2E', 'ACTIVE', 'legacy-default-v1',
       '["deepagent-egress-e2e"]', 'deepagent-e2e', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
WHERE NOT EXISTS (SELECT 1 FROM obs_system WHERE system_key = 'deepagent-e2e');

INSERT INTO obs_system_producer (producer, system_key, created_at)
SELECT 'deepagent-e2e-producer', 'deepagent-e2e', CURRENT_TIMESTAMP
WHERE NOT EXISTS (SELECT 1 FROM obs_system_producer WHERE producer = 'deepagent-e2e-producer');
