-- 在目标 V3 数据库执行。可重复执行，历史工单的 AI 审核字段保持为空。
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'repair_order' AND COLUMN_NAME = 'ai_audit_decision'),
  'DO 0', 'ALTER TABLE repair_order ADD COLUMN ai_audit_decision VARCHAR(16) NULL');
PREPARE ai_audit_ddl FROM @ddl;
EXECUTE ai_audit_ddl;
DEALLOCATE PREPARE ai_audit_ddl;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'repair_order' AND COLUMN_NAME = 'ai_audit_reason'),
  'DO 0', 'ALTER TABLE repair_order ADD COLUMN ai_audit_reason VARCHAR(200) NULL');
PREPARE ai_audit_ddl FROM @ddl;
EXECUTE ai_audit_ddl;
DEALLOCATE PREPARE ai_audit_ddl;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'repair_order' AND COLUMN_NAME = 'ai_audit_confidence'),
  'DO 0', 'ALTER TABLE repair_order ADD COLUMN ai_audit_confidence DECIMAL(5,4) NULL');
PREPARE ai_audit_ddl FROM @ddl;
EXECUTE ai_audit_ddl;
DEALLOCATE PREPARE ai_audit_ddl;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'repair_order' AND COLUMN_NAME = 'ai_audited_at'),
  'DO 0', 'ALTER TABLE repair_order ADD COLUMN ai_audited_at DATETIME NULL');
PREPARE ai_audit_ddl FROM @ddl;
EXECUTE ai_audit_ddl;
DEALLOCATE PREPARE ai_audit_ddl;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.STATISTICS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'repair_order' AND INDEX_NAME = 'idx_ai_audit_queue'),
  'DO 0', 'ALTER TABLE repair_order ADD INDEX idx_ai_audit_queue (status, ai_audit_decision, id)');
PREPARE ai_audit_ddl FROM @ddl;
EXECUTE ai_audit_ddl;
DEALLOCATE PREPARE ai_audit_ddl;
