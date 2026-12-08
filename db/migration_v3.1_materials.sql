-- 在目标 V3 数据库执行。仅添加器材、申请和流水表，可重复执行。
CREATE TABLE IF NOT EXISTS repair_material (
  id BIGINT NOT NULL AUTO_INCREMENT,
  name VARCHAR(64) NOT NULL,
  unit VARCHAR(12) NOT NULL,
  stock INT NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_repair_material_name (name),
  CONSTRAINT chk_repair_material_stock CHECK (stock >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='维修器材';

CREATE TABLE IF NOT EXISTS material_request (
  id BIGINT NOT NULL AUTO_INCREMENT,
  order_id BIGINT NOT NULL,
  material_id BIGINT NOT NULL,
  worker_id BIGINT NOT NULL,
  dispatch_count INT NOT NULL,
  created_by BIGINT NOT NULL,
  operation_key VARCHAR(80) NOT NULL,
  quantity INT NOT NULL,
  note VARCHAR(200) NULL,
  status ENUM('REQUESTED','PURCHASING','ISSUED','CANCELLED') NOT NULL DEFAULT 'REQUESTED',
  purchase_quantity INT NULL,
  return_pending TINYINT(1) NOT NULL DEFAULT 0 COMMENT '转单后是否待确认归还',
  version INT NOT NULL DEFAULT 0,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_material_request_operation (order_id, created_by, operation_key),
  KEY idx_material_request_order (order_id, worker_id, dispatch_count, material_id, status),
  KEY idx_material_request_status (status, id),
  CONSTRAINT fk_material_request_order FOREIGN KEY (order_id) REFERENCES repair_order (id),
  CONSTRAINT fk_material_request_item FOREIGN KEY (material_id) REFERENCES repair_material (id),
  CONSTRAINT fk_material_request_worker FOREIGN KEY (worker_id) REFERENCES sys_user (id),
  CONSTRAINT fk_material_request_creator FOREIGN KEY (created_by) REFERENCES sys_user (id),
  CONSTRAINT chk_material_request_quantity CHECK (quantity > 0),
  CONSTRAINT chk_material_purchase_quantity CHECK (purchase_quantity IS NULL OR purchase_quantity > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='工单器材领用与采购';

CREATE TABLE IF NOT EXISTS material_stock_log (
  id BIGINT NOT NULL AUTO_INCREMENT,
  material_id BIGINT NOT NULL,
  request_id BIGINT NULL,
  operator_id BIGINT NOT NULL,
  kind ENUM('STOCK_IN','PURCHASE_IN','ISSUE','RETURN_IN') NOT NULL,
  quantity INT NOT NULL,
  balance_after INT NOT NULL,
  operation_key VARCHAR(80) NULL,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_material_stock_operation (material_id, operation_key),
  KEY idx_material_stock_history (material_id, id),
  CONSTRAINT fk_material_stock_item FOREIGN KEY (material_id) REFERENCES repair_material (id),
  CONSTRAINT fk_material_stock_request FOREIGN KEY (request_id) REFERENCES material_request (id),
  CONSTRAINT fk_material_stock_operator FOREIGN KEY (operator_id) REFERENCES sys_user (id),
  CONSTRAINT chk_material_stock_quantity CHECK (quantity > 0 AND balance_after >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='器材出入库流水';

-- 兼容已执行过旧版 v3.1 的库：补齐退库流水类型和转单待归还字段（可重复执行）
SET @ddl = IF(EXISTS(
  SELECT 1 FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'material_stock_log'
    AND COLUMN_NAME = 'kind' AND COLUMN_TYPE LIKE '%RETURN_IN%'),
  'DO 0',
  'ALTER TABLE material_stock_log MODIFY COLUMN kind ENUM(''STOCK_IN'',''PURCHASE_IN'',''ISSUE'',''RETURN_IN'') NOT NULL');
PREPARE material_ddl FROM @ddl;
EXECUTE material_ddl;
DEALLOCATE PREPARE material_ddl;

SET @ddl = IF(EXISTS(
  SELECT 1 FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'material_request'
    AND COLUMN_NAME = 'return_pending'),
  'DO 0',
  'ALTER TABLE material_request ADD COLUMN return_pending TINYINT(1) NOT NULL DEFAULT 0 COMMENT ''转单后是否待确认归还''');
PREPARE material_ddl FROM @ddl;
EXECUTE material_ddl;
DEALLOCATE PREPARE material_ddl;
