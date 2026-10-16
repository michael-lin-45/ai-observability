-- Explicit local trace-only acceptance source. Not Studio, not a new production SDK profile.
-- Refuse to overwrite existing registrations; the runner checks the exact row afterwards.
INSERT INTO obs_system (system_key, display_name, status, mapping_profile, resource_service_names, deployment_environment, created_at, updated_at)
SELECT 'local46-traces-only', 'LOCAL46 trace-only acceptance fixture', 'ACTIVE', 'openjiuwen-v1', '["local46-traces-only-agent"]', 'local46-test', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
WHERE NOT EXISTS (SELECT 1 FROM obs_system WHERE system_key = 'local46-traces-only');
