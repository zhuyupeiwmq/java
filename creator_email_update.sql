-- Add creator_email column to t_model.
ALTER TABLE t_model
  ADD COLUMN creator_email VARCHAR(255);

-- Populate creator_email using the latest login_time entry
-- from t_system_user where cn_name matches t_model.creator.
UPDATE t_model m
SET m.creator_email = (
  SELECT tsu.name
  FROM t_system_user tsu
  WHERE tsu.cn_name = m.creator
  ORDER BY tsu.login_time DESC
  LIMIT 1
)
WHERE m.status != 2;

-- Optional checks:
-- SELECT name FROM t_system_user
-- WHERE cn_name IN (SELECT DISTINCT creator FROM t_model WHERE status != 2);
--
-- SELECT creator, creator_email FROM t_model WHERE status != 2;
