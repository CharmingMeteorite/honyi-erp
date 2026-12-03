# 弘毅教具导入 Runbook

> **STOP（2026-10-23）：本 Runbook 的旧步骤不得执行。业务方决定直接采用 Excel 中的管理人员和学校位置原文，不再使用教务库 `ems.campus`，也不把学校建成库存仓库。旧导入器原有写入逻辑会创建仓库及期初库存，现已在写入前阻断；`-Apply` 路径不符合现行映射。品牌为“可旺”、型号为“机器狗”；本轮拟定品牌编码 `BRAND-KW`、产品编码 `JG-KW-JQG-001`，产品显示名“可旺机器狗”。旧 manifest 的 `KW-001 / 可旺 / 标准` 不能执行。追加迁移 V20 只准备台账文本字段，尚未执行。产品分类/单位、编号歧义、快照口径及新位置快照导入流程仍须核实和实现；不得运行旧 `-Apply`、`flyway:migrate`、创建部门/账号/仓库/产品或部署。**

状态：第一阶段完成，**尚未执行 V19 迁移、正式导入或部署**。本 Runbook 是审批后的执行步骤，不是当前已执行记录。  
适用目标：`192.168.1.247:3307/erp`（MySQL 8.0.46，当前 Flyway V18）。  
关联报告：[只读对账报告](TEACHING_AID_IMPORT_RECONCILIATION.md)、[第一阶段报告](TEACHING_AID_IMPORT_PHASE1_REPORT.md)。

## 0. 角色与审批

至少需要以下角色共同签字：

| 角色 | 职责 |
|---|---|
| 业务负责人 | 确认 10 个异常编号、空保管人策略、`P5_*` 数据处置、试点范围 |
| 系统管理员 | 创建部门/账号、执行 V19、运行导入、验收 |
| DBA | 备份、恢复演练、回滚授权、数据库变更窗口 |
| 审批人 | 明确批准 V19 迁移、试点 apply、全量 apply；三者应分别批准 |

未取得审批前，只能运行 dry-run；dry-run 也必须使用只读报告，不得加 `-Apply`。

## 1. 固定工件

| 工件 | 路径 | 校验 |
|---|---|---|
| 源工作簿 | `F:\codexerp\弘毅教具存放位置共享表格.xlsx` | SHA-256 `69C1BAD1…B17452` |
| 全量清单 | `C:\Users\HauCheng\Documents\默认项目\hongyi-erp-import\manifest.json` | SHA-256 `F4342173…CE7897` |
| 试点清单 | `...\manifest-pilot.json` | SHA-256 `8E485016…AFE4621` |
| Java 导入 jar | `F:\codexerp\erp\target\erp-0.0.1-SNAPSHOT.jar` | 69,955,033 bytes；SHA-256 `5C9ED4F5…33DFF7` |
| 包装脚本 | `F:\codexerp\scripts\import-teaching-aid.ps1` | 默认 dry-run；apply 需 `-ConfirmApply` |
| V19 迁移 | `F:\codexerp\erp\src\main\resources\db\migration\V19__create_teaching_aid_import_audit.sql` | 未执行 |
| V19 回滚 | `F:\codexerp\docs\sql\rollback-v19-teaching-aid-audit.sql` | 仅审批后使用 |
| 业务诊断 | `F:\codexerp\docs\sql\diagnose-teaching-aid-import.sql` | 只读 |
| 业务回滚模板 | `F:\codexerp\docs\sql\rollback-teaching-aid-business.sql` | 仅干净试点，默认注释 |
| 当前全量备份 | `F:\codexerp\.local\backups\erp-20261022-135947.sql` | SHA-256 `0D2B795E…92FA`，42 表，V18 |

任何清单/源文件哈希变化，都必须重新跑对账并重新审批；不能沿用旧报告。

## 2. 写入前检查

### 2.1 确认目标库与端口

在 `F:\codexerp` 加载既有 `.env`（只进入进程环境，不打印凭据）：

```powershell
$envFile = 'F:\codexerp\.env'
Get-Content $envFile | ForEach-Object {
    if ($_ -match '^([A-Za-z_][A-Za-z0-9_]*)=(.*)$') {
        [Environment]::SetEnvironmentVariable($matches[1], $matches[2], 'Process')
    }
}
if ($env:DB_URL -notmatch '^jdbc:mysql://192\.168\.1\.247:3307/erp(?:\?|$)') {
    throw 'DB_URL 不是指定目标'
}
```

然后只读确认：

```powershell
cd F:\codexerp\erp
.\mvnw.cmd flyway:info
```

预期：`Schema version: 18`；V1–V18 全部 Success；V19 显示 Pending。  
`flyway:info` 会显示 JDBC URL，但不会显示密码。不要把它复制到公开工单。

> 客户端连 3307，服务端自报 `@@port=3306`。必须通过 1Panel/容器配置或网络负责人确认 3307 确实映射到目标 `erp` 实例。若不能独立确认，停止，不得写入。

### 2.2 备份与恢复演练

当前 13:59 的备份是首次写入前的基线，已核验；在执行 V19/创建账号前无需重复生成。完成 V19 和账号创建后、试点 apply 前，必须再生成并核验一份新的全量备份。

```powershell
cd F:\codexerp
.\scripts\backup-mysql.ps1
```

记录输出路径、字节数、SHA-256；确认文件含 `Dump completed on`、`flyway_schema_history`、42 个 `CREATE TABLE`、V18，且不含 V19。备份脚本只在退出码 0、文件大小合理且完成标记存在时才生成 `.sql`；`.partial` 不能当备份。

恢复演练必须按 `F:\codexerp\docs\database-backup-restore.md` 在**隔离 MySQL 实例**进行。该 dump 含 `CREATE DATABASE/USE erp`，绝不能把恢复命令指向当前目标库。若本轮不演练，必须由审批人书面接受“仅做文件/哈希/完成标记核验”的风险；否则不得进入 apply。

### 2.3 创建部门和账号（不自动建号）

顺序必须是：**先部门，后账号**。否则账号无法归属，设备保管人无法解析。

在 ERP 系统管理页面创建：

- 部门编码：`DEPT-JG`
- 部门名称：`教具管理部`
- 状态：启用
- 父级/负责人/排序：按实际组织设置；不要改代码和名称

再在“教具管理部”下创建 9 个账号。真实姓名必须与下表**完全一致**；用户名和工号建议按表设置，但程序匹配的是“真实姓名 + 部门”，不是用户名。初始密码由管理员当面设置，不写入文档、不提交 Git。

| 真实姓名 | 建议用户名 | 工号 | 设备数 |
|---|---|---|---:|
| 顾以诗 | `hy_guyishi` | HY001 | 30 |
| 王靖淞 | `hy_wangjingsong` | HY002 | 22 |
| 罗丽琼 | `hy_luoliqiong` | HY003 | 25 |
| 赖雨豪 | `hy_laiyuhao` | HY004 | 22 |
| 谢文豪 | `hy_xiewenhao` | HY005 | 20 |
| 黄香云 | `hy_huangxiangyun` | HY006 | 15（试点必需） |
| 卢志静 | `hy_luzhijing` | HY007 | 15 |
| 邱帅 | `hy_qiushuai` | HY008 | 12 |
| 潘家豪 | `hy_panjiahao` | HY009 | 7 |

要求：

- 账号必须启用，且部门必须是 `DEPT-JG / 教具管理部`。
- 教具管理部内真实姓名必须唯一；若同名多人，程序会标记 `NEW_CUSTODIAN_AMBIGUOUS` 并留空，不猜测。
- 其他部门的同名人员不会误匹配；程序先在教具管理部内筛选，再要求唯一。
- 东盛 17 台“（兼职）”不建占位账号，保管人留空。

创建后跑一次全量 dry-run，预期 `保管人未解析: 0`、`缺账号: 0`、`空保管人: 17`（如果部门/账号正确）。若仍大于 0，按报告中的姓名和原因修正，不要加 `-AllowUnresolvedCustodian` 绕过。

### 2.4 执行 V19 迁移（需单独审批）

V19 只新增 `imp_teaching_aid_batch` 和 `imp_teaching_aid_row` 两张审计表，不改业务表。导入包装脚本显式设置 `spring.flyway.enabled=false`，所以**必须单独迁移**。

```powershell
cd F:\codexerp\erp
.\mvnw.cmd flyway:info
.\mvnw.cmd flyway:migrate
.\mvnw.cmd flyway:info
```

预期：V19 从 Pending 变为 Success；表数量从 42 变为 44；业务设备/库存/期初仍为 0。  
若 V19 失败，不要重复执行或手工改 `flyway_schema_history`；先保留日志，按 DBA 流程处理。

迁移完成后，**再做一次全量备份**，作为第一笔业务写入前的回滚点：

```powershell
cd F:\codexerp
.\scripts\backup-mysql.ps1
```

### 2.5 业务前置条件

- 10 个冻结编号已核对实物并形成书面结论；在结论前，`manifest.json` 中这些行的 `importable=false` / `batch=HOLD` 不得改动。
- `P5_*` 回归数据的处置已确认。建议在导入前禁用/隔离而不是删除；若删除，必须先备份并单独审批。
- 168 台有真实保管人的设备：账号已建，dry-run 显示 `unresolved=0`。若审批允许空保管人，必须明确记录允许的行数和姓名范围，并在 apply 时加 `-AllowUnresolvedCustodian`。
- 端口映射、恢复演练、V19、备份四项均已完成/书面接受。

## 3. 只读预检（不写库）

全量：

```powershell
cd F:\codexerp
.\scripts\import-teaching-aid.ps1 `
  -Manifest "C:\Users\HauCheng\Documents\默认项目\hongyi-erp-import\manifest.json"
```

试点：

```powershell
.\scripts\import-teaching-aid.ps1 `
  -Manifest "C:\Users\HauCheng\Documents\默认项目\hongyi-erp-import\manifest-pilot.json"
```

检查报告：

- `status` 必须是 `VALIDATED`。
- `conflictRows` 必须为 0。
- `warehouseConflicts` 必须为 0。
- 全量 `existingDeviceMatches` 在试点前应为 0；试点后应为 15（目标仓库 15）。
- 全量 `newCandidates` 试点前 185；试点后 170。
- `unresolvedCustodianRows` 在账号就绪后必须为 0，除非有明确空保管人审批。
- `blankManagerRows` 应为 17。
- `missingManagerAccounts` 应为 0（全量）或 1（试点前的黄香云；试点前必须补上）。

报告默认写入 `F:\codexerp\.local\import\`；记录文件名和 SHA-256，附到审批记录。

## 4. 试点 apply（胜利笕成 15 台）

前置：V19 Success；`DEPT-JG` 和 `黄香云` 已存在；全量或试点 dry-run `unresolved=0`；第一笔写入前备份已核验。

```powershell
cd F:\codexerp
.\scripts\import-teaching-aid.ps1 `
  -Manifest "C:\Users\HauCheng\Documents\默认项目\hongyi-erp-import\manifest-pilot.json" `
  -Apply -ConfirmApply
```

只有审批明确允许空保管人时，才追加 `-AllowUnresolvedCustodian`；试点当前有 15 台真实保管人，正常不应需要该开关。

预期报告：`status=APPLIED`，`createdDevices=15`，`reusedDevices=0`，`createdOpenings=1`，`completedOpenings=1`，`conflictRows=0`，`auditBatchId` 非空。

## 5. 试点验收

### 5.1 报告与审计

用报告中 `batchNo` 查询（把 `<BATCH_NO>` 替换为实际值）：

```sql
SELECT id, batch_no, status, total_rows, importable_rows, held_rows,
       created_devices, reused_devices, created_openings, completed_openings,
       conflict_rows, started_at, completed_at
FROM imp_teaching_aid_batch
WHERE batch_no = '<BATCH_NO>';

SELECT result_status, COUNT(*) FROM imp_teaching_aid_row
WHERE batch_id = (SELECT id FROM imp_teaching_aid_batch WHERE batch_no = '<BATCH_NO>')
GROUP BY result_status;
```

预期：批次 `COMPLETED`；15 行；`IMPORTED_AND_OPENED=15`；无 `HELD`/`CONFLICT`。

### 5.2 业务核对

- 设备：胜利笕成仓库 15 台，物资 `KW-001 可旺`，状态 `IN_STOCK`，保管人黄香云。
- 期初：1 张，状态 `COMPLETED`，明细 15 台，库存数量 15。
- 设备编号：与试点清单 15 个编号逐台一致，原始编号和源行号可在报告/审计行中追溯。
- 操作日志：应有 15 次设备创建和 1 次期初完成；日志保留，不删除。
- 库存流水：应有 1 条 `OPENING_BALANCE`，方向 `IN`，数量 15。

抽样 SQL：

```sql
SELECT w.warehouse_code, w.warehouse_name, COUNT(*) AS devices
FROM asset_devices d JOIN wh_warehouses w ON w.id = d.warehouse_id
WHERE w.warehouse_code = 'SCH-03'
GROUP BY w.warehouse_code, w.warehouse_name;

SELECT o.opening_no, o.status, i.quantity,
       (SELECT COUNT(*) FROM inv_opening_balance_devices od WHERE od.opening_id = o.id) AS device_count
FROM inv_opening_balances o
JOIN inv_opening_balance_items i ON i.opening_id = o.id
WHERE o.warehouse_id = (SELECT id FROM wh_warehouses WHERE warehouse_code = 'SCH-03');

SELECT s.quantity, s.locked_quantity
FROM inv_stocks s
JOIN wh_warehouses w ON w.id = s.warehouse_id
JOIN md_products p ON p.id = s.product_id
WHERE w.warehouse_code = 'SCH-03' AND p.product_code = 'KW-001';
```

### 5.3 试点验收门槛

以下全部满足才进入全量：

- 15 台设备、1 张期初、库存 15 完全一致。
- 无冲突、无重复设备、无空仓库设备、无未完成期初。
- 保管人、学校、编号逐台正确；至少业务方抽查 15 台并签字。
- 审计批次/行/报告可追溯；失败/回滚路径已确认。
- 试点期间没有用户手工改动这些设备；若有，先停止并重新评估。

## 6. 全量 apply

试点验收后，先做**新的**全量备份，再跑全量 dry-run：

```powershell
cd F:\codexerp
.\scripts\backup-mysql.ps1
.\scripts\import-teaching-aid.ps1 `
  -Manifest "C:\Users\HauCheng\Documents\默认项目\hongyi-erp-import\manifest.json"
```

预期：`status=VALIDATED`；`existingDeviceMatches=15`（全部在目标仓库）；`newCandidates=170`；`conflictRows=0`；`unresolvedCustodianRows=0`；`blankManagerRows=17`。  
若试点后有手工改动，现有设备可能变为冲突；不要强行 apply，先查清。

全量 apply：

```powershell
.\scripts\import-teaching-aid.ps1 `
  -Manifest "C:\Users\HauCheng\Documents\默认项目\hongyi-erp-import\manifest.json" `
  -Apply -ConfirmApply
```

预期：`createdDevices=170`，`reusedDevices=15`，`createdOpenings=16`，`completedOpenings=16`，`conflictRows=0`；总设备 185、期初单 17、学校仓库 17。  
若从未做试点，则预期 `createdDevices=185`、`createdOpenings=17`；这也允许，但会失去试点隔离。

## 7. 全量验收

```sql
SELECT COUNT(*) AS devices FROM asset_devices;
SELECT COUNT(*) AS warehouses FROM wh_warehouses WHERE warehouse_code LIKE 'SCH-%';
SELECT COUNT(*) AS openings FROM inv_opening_balances;
SELECT SUM(quantity) AS stock_total FROM inv_stocks;

SELECT w.warehouse_code, w.warehouse_name, COUNT(d.id) AS devices
FROM wh_warehouses w LEFT JOIN asset_devices d ON d.warehouse_id = w.id
WHERE w.warehouse_code LIKE 'SCH-%'
GROUP BY w.warehouse_code, w.warehouse_name
ORDER BY w.warehouse_code;

SELECT COUNT(*) AS devices_without_warehouse
FROM asset_devices WHERE warehouse_id IS NULL;

SELECT COUNT(*) AS stock_mismatch
FROM inv_stocks s
WHERE s.quantity <> (
    SELECT COUNT(*) FROM asset_devices d
    WHERE d.warehouse_id = s.warehouse_id AND d.product_id = s.product_id
      AND d.status = 'IN_STOCK'
);

SELECT COUNT(*) AS opening_mismatch
FROM inv_opening_balances o
JOIN inv_opening_balance_items i ON i.opening_id = o.id
WHERE i.quantity <> (
    SELECT COUNT(*) FROM inv_opening_balance_devices od WHERE od.opening_id = o.id
);
```

预期：设备 185；学校仓库 17；期初 17；库存合计 185；设备无空仓库；库存/期初无不一致。  
另查审计批次：试点 1 条 + 全量 1 条，均 `COMPLETED`，行数分别为 15/195（全量批次包含 10 个 HELD 行和 15 个 EXISTING_IN_TARGET 行）。最终以报告字段为准。

## 8. 回滚

### 8.1 首选：整库恢复

适用：任何不确定、后续已有业务、全量导入错误、审计/库存不一致。

1. 立即停止写入/停应用入口，保留当前日志、报告、审计表。
2. 选择 apply 前最近一次已核验备份（试点前或全量前）。
3. 按 `F:\codexerp\docs\database-backup-restore.md` 在隔离实例验证后，由 DBA 在维护窗口恢复。
4. 恢复后核对 Flyway、设备/库存/期初计数、用户/部门、V19 表；重新跑 dry-run。

该 dump 含 `CREATE DATABASE/USE erp`，绝不能把恢复命令指向错误实例。

### 8.2 V19 审计表回滚

V19 是纯增量；通常**保留**，即使业务回滚也不需要删。只有在确定放弃导入审计功能、且已导出审计数据时，才执行：

`F:\codexerp\docs\sql\rollback-v19-teaching-aid-audit.sql`

注意：脚本只 drop 两张审计表，不自动删 `flyway_schema_history` 的 V19 行。若要重新应用 V19，必须单独审批删除版本 19 历史行，再 `flyway:info`/`migrate`；不要盲目 `flyway repair`。

### 8.3 外科回滚（仅干净试点）

仅适用于：只跑过试点、未跑全量、无任何后续业务、所有新建设备仍在目标仓库且为 `IN_STOCK`、无锁定库存、无复用后完成期初。

步骤：

1. 用 `F:\codexerp\docs\sql\diagnose-teaching-aid-import.sql` 诊断，所有“must_be_zero”必须为 0。
2. 用 `F:\codexerp\docs\sql\rollback-teaching-aid-business.sql` 的注释模板，由 DBA 在事务中逐条执行；默认不要整文件运行。
3. 回滚后保留审计行（device/opening 外键置空）和 `report_json`；批次状态改为 `ROLLED_BACK`。
4. 不删除部门、物资、品牌、单位、学校仓库、用户；后续重试可复用。
5. 不删除 `sys_operation_log`；保留审计证据。
6. 重新 dry-run，确认设备/期初不再匹配；再决定是否重试或整库恢复。

任何一项诊断不为 0，停止外科回滚，改用整库恢复。

## 9. 失败处理

- dry-run `BLOCKED`：按 `blockers` 修正；不要加开关绕过冲突。
- apply 失败：事务回滚；审计批次会以 `FAILED` 保留（独立事务）。读取报告中的 `blockers` 和 `error_message`，不要立即重试。
- apply 部分成功：正常情况下不应发生（全有或全无）；若发生，按事故处理，立即停止写入并整库恢复，不要外科删除。
- 进程崩溃：可能留下 `RUNNING` 批次；检查审计表、设备和库存，必要时整库恢复。不要手工把批次改成 `COMPLETED`。
- 重复 apply：期初 `clientRequestId` 确定性生成，已完成设备会被识别为 `EXISTING_IN_TARGET`；但仍会新增审计批次记录。重复 apply 前必须重新 dry-run。

## 10. 审批记录

| 事项 | 结论 | 审批人 | 日期 | 证据 |
|---|---|---|---|---|
| 10 个异常编号处理 | 待定 |  |  | 实物核对表 |
| 空保管人策略（168 台） | 待定 |  |  | 报告/邮件 |
| `P5_*` 数据处置 | 待定 |  |  | 变更单 |
| 端口映射确认 | 待定 |  |  | 1Panel/网络截图 |
| 备份恢复演练/接受 | 待定 |  |  | 备份哈希/演练记录 |
| V19 迁移 | 待定 |  |  | `flyway:info` |
| 试点 apply | 待定 |  |  | 试点报告 |
| 全量 apply | 待定 |  |  | 全量报告 |

未完成上述记录前，不得进入下一步。
