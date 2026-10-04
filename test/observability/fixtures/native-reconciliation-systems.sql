-- Only run in the owned fresh Task6 database, before native traffic starts.
INSERT INTO obs_system (system_key, display_name, status, mapping_profile, resource_service_names, deployment_environment, created_at, updated_at)
VALUES ('native-jiuwen', 'Native Jiuwen local acceptance', 'ACTIVE', 'openjiuwen-v1', '["native-jiuwen-e2e"]', 'local-acceptance', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP);
INSERT INTO obs_system_producer (producer, system_key, created_at)
VALUES ('native-jiuwen-e2e', 'native-jiuwen', CURRENT_TIMESTAMP);
