-- v3.2 器材退库：material_stock_log.kind 增加 RETURN_IN（退库回补）
-- 适用：已执行过 migration_v3.1_materials.sql 的库
ALTER TABLE material_stock_log
    MODIFY COLUMN kind ENUM ('STOCK_IN', 'PURCHASE_IN', 'ISSUE', 'RETURN_IN') NOT NULL;
