-- 维修器材演示数据（可重复执行，不会覆盖已有库存）
-- 用法：mysql --default-character-set=utf8mb4 -uroot -p campus_repair < db/seed_materials_demo.sql
-- 前置：已执行 db/migration_v3.1_materials.sql，且库内存在 job_no = 'admin1' 的管理员账号
--
-- 幂等规则：
--   1) 器材按 name 唯一键去重，已存在则不改动库存；
--   2) 初始库存只加一次，靠 material_stock_log 的 operation_key（seed:v3.1:*）判断；
--   3) 初始库存同时写入一条 STOCK_IN 流水，保证「出入库流水」有账可查。
-- 重复执行不会重复加库存，也不会把已被领用扣减的库存重置回初始值。

CREATE TEMPORARY TABLE seed_material (
  name VARCHAR(64) NOT NULL,
  unit VARCHAR(12) NOT NULL,
  qty INT NOT NULL,
  op_key VARCHAR(80) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT INTO seed_material (name, unit, qty, op_key) VALUES
  ('LED 灯泡 E27 9W',        '个', 24, 'seed:v3.1:led-bulb'),
  ('LED 灯座 E27',           '个', 10, 'seed:v3.1:led-socket'),
  ('水龙头阀芯 35mm',        '个',  6, 'seed:v3.1:faucet-cartridge'),
  ('门锁执手 铝合金',        '套',  4, 'seed:v3.1:door-handle'),
  ('网线水晶头 RJ45',        '盒',  3, 'seed:v3.1:rj45-plug'),
  ('空调滤网 挂机通用',      '片',  8, 'seed:v3.1:ac-filter'),
  ('三角阀 4 分',            '个',  5, 'seed:v3.1:angle-valve'),
  ('玻璃胶 中性硅酮',        '支', 12, 'seed:v3.1:silicone');

-- 1. 建器材，库存从 0 开始；同名已存在时只做空更新
INSERT INTO repair_material (name, unit, stock)
SELECT name, unit, 0 FROM seed_material
ON DUPLICATE KEY UPDATE stock = stock;

-- 2. 首次执行时补初始库存（仅当该器材还没有初始化流水）
UPDATE repair_material m
JOIN seed_material s ON s.name = m.name
JOIN sys_user u ON u.job_no = 'admin1'
SET m.stock = m.stock + s.qty
WHERE NOT EXISTS (
  SELECT 1 FROM material_stock_log l
  WHERE l.material_id = m.id AND l.operation_key = s.op_key
);

-- 3. 记录初始化入库流水；已有同名操作流水时被唯一键挡掉
INSERT IGNORE INTO material_stock_log
  (material_id, request_id, operator_id, kind, quantity, balance_after, operation_key)
SELECT m.id, NULL, u.id, 'STOCK_IN', s.qty, m.stock, s.op_key
FROM repair_material m
JOIN seed_material s ON s.name = m.name
JOIN sys_user u ON u.job_no = 'admin1';

DROP TEMPORARY TABLE seed_material;

SELECT m.id, m.name, m.unit, m.stock
FROM repair_material m
ORDER BY m.id;
