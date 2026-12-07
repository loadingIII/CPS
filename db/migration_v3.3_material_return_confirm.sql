-- v3.3 器材「转单待归还确认」：已发放的申请在转单后标记为待确认，由师傅确认归还或已用于本单
-- 适用：已执行过 migration_v3.1_materials.sql / v3.2 的库
ALTER TABLE material_request
    ADD COLUMN return_pending TINYINT(1) NOT NULL DEFAULT 0 COMMENT '转单后是否待确认归还';
