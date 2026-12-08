# 数据库脚本

本目录只保留运行当前版本所需的最小脚本集，与 `../../design/数据库设计.md` 配套。

## 文件

| 文件 | 用途 |
|---|---|
| `init.sql` | **一键脚本**：建库 + 15 张基础表 + 演示数据。会 `DROP` 并重建 `campus_repair`，执行前请备份 |
| `migration_v3.1_materials.sql` | 器材、工单领用申请、出入库流水三张表（含退库流水类型和转单待归还字段）。在目标库执行，可重复运行 |
| `migration_v3.2_ai_audit.sql` | AI 审核记录字段和待审队列索引。在目标库执行，可重复运行 |

`init.sql` 已包含 R2 派单调度、R3 智能助手等基础字段；上面两份增量脚本对应 `init.sql` 之后新增的功能。

## 全新安装

```bash
# 在 CPS/ 目录下执行；会 DROP 并重建 campus_repair 库
mysql --default-character-set=utf8mb4 -uroot -p < db/init.sql
mysql --default-character-set=utf8mb4 -uroot -p campus_repair < db/migration_v3.1_materials.sql
mysql --default-character-set=utf8mb4 -uroot -p campus_repair < db/migration_v3.2_ai_audit.sql
```

导入后启动后端即可登录，账号密码统一 `123456`。

## 已有 V3 库

只需补齐增量部分：

```bash
mysql --default-character-set=utf8mb4 -uroot -p campus_repair < db/migration_v3.1_materials.sql
mysql --default-character-set=utf8mb4 -uroot -p campus_repair < db/migration_v3.2_ai_audit.sql
```

执行后重启后端（JVM 不会热加载实体字段）。如使用独立演示库，把命令中的库名换成后端连接的库名。

旧版本库不再提供逐级迁移脚本：备份数据后直接用 `db/init.sql` 重建。

## 连接参数

默认与 `backend/.env` 一致：`localhost:3306`、库名 `campus_repair`、用户 `root`、密码 `123321`。
如不同，改 `.env` 的 `DB_URL / DB_USERNAME / DB_PASSWORD`，或执行时加 `-h / -P / -u`。
