-- B7-59: reconcile only launcher-owned grants for these three demo accounts.
SET AUTOCOMMIT FALSE;

DELETE FROM obs_user_system_scope
WHERE granted_by = 'manual-seed'
  AND system_key NOT IN ('mbank-demo', 'mobile-bank-jiuwen-java')
  AND user_id IN (
      SELECT id FROM auth_user
      WHERE username IN ('jiuwen-operator', 'jiuwen-viewer', 'jiuwen-auditor')
  );

INSERT INTO obs_user_system_scope (user_id, system_key, granted_by, created_at)
SELECT u.id, s.system_key, 'manual-seed', CURRENT_TIMESTAMP
FROM auth_user u
JOIN obs_system s ON s.system_key IN ('mbank-demo', 'mobile-bank-jiuwen-java')
WHERE u.username IN ('jiuwen-operator', 'jiuwen-viewer', 'jiuwen-auditor')
  AND NOT EXISTS (
      SELECT 1 FROM obs_user_system_scope g
      WHERE g.user_id = u.id AND g.system_key = s.system_key
  );

COMMIT;
