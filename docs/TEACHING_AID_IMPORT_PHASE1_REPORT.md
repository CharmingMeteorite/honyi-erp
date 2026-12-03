# 弘毅教具导入第一阶段报告

> **2026-10-23 后续核验更正：本报告中的 185 条“可导入”、17 个“新建学校仓库”、`KW-001` 产品主档和试点方案均为旧提案，不是当前映射。业务方现决定直接保留 Excel 的管理人员和存放位置原文，不再使用 `ems.campus` 对应学校，也不把学校建成库存仓库。旧 `apply` 已在写入前阻断；本报告的数量不得作为新位置快照导入的预览或执行结果。当前决定及尚未执行的 V20 字段准备见 `ERP_REAL_DATA_MAPPING.md`。**

报告日期：2026-10-22（Asia/Shanghai）  
阶段：代码适配 + 构建测试 + 真实库只读对账 + 备份核验  
结论：**第一阶段完成；`VALIDATED`，0 冲突；但尚未满足正式 apply 的全部前置条件，未执行 V19、未导入、未部署。**

## 1. 范围与结论

本阶段严格限制在以下工作：

- 阅读并适配现有 ERP 代码，新增正式的 Java 导入程序；
- 运行自动化测试和构建；
- 对真实 ERP 库做只读对账；
- 创建并核验完整备份；
- 编写迁移、导入、验收和回滚文档。

本阶段**没有**执行：

- V19 数据库迁移；
- 创建部门或用户账号；
- 任何设备、库存、期初单、审计批次的正式写入；
- 部署新 jar 或修改生产配置；
- 删除 `P5_*` 回归数据；
- 备份恢复演练（仅完成备份文件核验）。

全量清单 195 行中，185 行可导入，10 行因编号异常冻结。可导入设备全部是新增候选：**现有设备精确匹配 0，新增候选 185，冲突 0**。当前 apply 的主要阻塞不是数据冲突，而是 168 台设备的保管人账号尚不存在、V19 未迁移，以及若干业务/运维前置条件未确认。

## 2. 数量结果

### 2.1 全量

| 指标 | 数量 |
|---|---:|
| 原始有效记录 | 195 |
| 学校 | 17 |
| 可导入 | 185 |
| 冻结/待核对 | 10 |
| 试点 | 15 |
| 现有设备精确匹配 | 0 |
| 其中：已在目标学校仓库 | 0 |
| 其中：已存在但未归属仓库 | 0 |
| 新增候选 | 185 |
| 冲突行 | 0 |
| 保管人未解析 | 168 |
| 空保管人（“（兼职）”） | 17 |
| 缺少的管理员账号 | 9 |
| 计划新建学校仓库 | 17 |
| 已有学校仓库 | 0 |
| 仓库冲突 | 0 |

逐行状态：

| 状态 | 行数 |
|---|---:|
| `HELD` | 10 |
| `NEW_CUSTODIAN_UNRESOLVED` | 168 |
| `NEW_NO_CUSTODIAN` | 17 |

### 2.2 按学校

| 代码 | 学校 | 可导入 | 冻结 | 新增 | 未解析保管人 |
|---|---|---:|---:|---:|---:|
| SCH-01 | 高桥金帆 | 11 | 1 | 11 | 11 |
| SCH-02 | 益农 | 7 | 1 | 7 | 7 |
| SCH-03 | 胜利笕成 | 15 | 0 | 15 | 15 |
| SCH-04 | 十四中 | 7 | 1 | 7 | 7 |
| SCH-05 | 时代小学 | 9 | 0 | 9 | 9 |
| SCH-06 | 崇化小学 | 5 | 2 | 5 | 5 |
| SCH-07 | 天长东坡路 | 11 | 0 | 11 | 11 |
| SCH-08 | 丁荷小学（枣园） | 19 | 1 | 19 | 19 |
| SCH-09 | 东盛 | 17 | 0 | 17 | 0 |
| SCH-10 | 彭志小学 | 15 | 0 | 15 | 15 |
| SCH-11 | 杭州实验 | 12 | 0 | 12 | 12 |
| SCH-12 | 采荷一小 | 12 | 0 | 12 | 12 |
| SCH-13 | 东城二小 | 12 | 0 | 12 | 12 |
| SCH-14 | 文晖 | 10 | 1 | 10 | 10 |
| SCH-15 | 文海凌云 | 10 | 0 | 10 | 10 |
| SCH-16 | 金惠 | 5 | 3 | 5 | 5 |
| SCH-17 | 天地实验 | 8 | 0 | 8 | 8 |
| **合计** |  | **185** | **10** | **185** | **168** |

### 2.3 试点

| 指标 | 数量 |
|---|---:|
| 总行数 | 15 |
| 可导入 | 15 |
| 冻结 | 0 |
| 新增候选 | 15 |
| 冲突 | 0 |
| 保管人未解析 | 15 |
| 缺少账号 | 1（黄香云） |
| 新建学校仓库 | 1（SCH-03 胜利笕成） |

试点清单是 `manifest-pilot.json`，由 `make_pilot_manifest.py` 从全量清单确定性派生；全量 `manifest.json` 仍然是 195 行权威来源。试点 apply 前必须创建 `DEPT-JG / 教具管理部` 和 `黄香云` 账号。

### 2.4 冻结编号

| 源行 | 序号 | 原始编号 | 规范化 | 原因 |
|---:|---:|---|---|---|
| 12 | 10 | `OLCE` | `OLCE` | 非严格十六进制，疑似 O/0、I/1 混淆 |
| 18 | 16 | `2E 99` | `2E99` | 编号中间有空格 |
| 55 | 38 | `BOCE` | `BOCE` | 非严格十六进制，疑似 O/0、I/1 混淆 |
| 70 | 53 | `oo61` | `oo61` | 非严格十六进制，疑似 O/0、I/1 混淆 |
| 75 | 58 | `BEOF` | `BEOF` | 非严格十六进制，疑似 O/0、I/1 混淆 |
| 121 | 89 | `ABID` | `ABID` | 非严格十六进制，疑似 O/0、I/1 混淆 |
| 125 | 93 | `51OE` | `51OE` | 非严格十六进制，疑似 O/0、I/1 混淆 |
| 126 | 94 | `DO13` | `DO13` | 非严格十六进制，疑似 O/0、I/1 混淆 |
| 197 | 157 | `4ODA` | `4ODA` | 非严格十六进制，疑似 O/0、I/1 混淆 |
| 218 | 178 | `OF93` | `OF93` | 非严格十六进制，疑似 O/0、I/1 混淆 |

这些编号需先核对实物标签并由业务方确认；程序不会猜测替换。源行 58 的 `6B03 ` 仅尾部空格，按 `6B03` 导入，原始值保留。

## 3. 真实库与源文件

### 3.1 目标环境

| 项目 | 结果 |
|---|---|
| JDBC 目标 | `192.168.1.247:3307/erp`（从既有 `.env` 读取，未输出凭据） |
| MySQL | 8.0.46 |
| `DATABASE()` | `erp` |
| 服务端 `@@port` | `3306` |
| 表数量 | 42 |
| Flyway 最新成功版本 | V18，0 条失败 |
| V19 审计表 | 不存在；`imp_teaching_aid%` 计数 0 |

当前业务数据（预检前后一致）：

| 表/对象 | 数量 |
|---|---:|
| `asset_devices` | 0 |
| `asset_device_history` | 0 |
| `inv_stocks` | 0 |
| `inv_opening_balances` | 0 |
| `inv_opening_balance_items` | 0 |
| `inv_opening_balance_devices` | 0 |
| `sys_user` | 2 |
| `sys_department` | 3 |
| `wh_warehouses` | 2 |
| `md_products` | 2 |
| `imp_teaching_aid_batch` / `_row` | 0 / 0 |

现有 `P5_*` 数据仍在：3 个部门、1 个用户、2 个物资、2 个仓库，0 台设备。其处置未确认，本阶段未删除或修改。

### 3.2 权威文件

| 对象 | 大小 | SHA-256 |
|---|---:|---|
| 源工作簿 `F:\codexerp\弘毅教具存放位置共享表格.xlsx` | 19,121 bytes | `69C1BAD10D7A2F1A0AB34FE506A4107D3CCB383FD7BB825B6A68479536B17452` |
| `manifest.json` | 95,065 bytes | `F43421733B211C179789C2719C3EAED50B092F5C1E3082D1808B17DB91CE7897` |
| `manifest-pilot.json` | 9,243 bytes | `8E485016FC9B13B08F854DF61EB470405B8244B27FBDCB3F2F74922ADAFE4621` |
| `manifest.csv` | 19,815 bytes | `DCFDAC7D8096EBA9BEB68E6E4E6EDEFFBD03790752D7D690217B7AE2793BABD3` |

### 3.3 最终预检报告

| 报告 | 路径 | 大小 | SHA-256 |
|---|---|---:|---|
| 全量 | `F:\codexerp\.local\import\teaching-aid-import-20261022-151420.json` | 134,505 | `492BB36E65F67103EABAE1DE8C3BD9A923C8B5DC78DA42B84829FA1EB08A63AB` |
| 试点 | `F:\codexerp\.local\import\teaching-aid-import-20261022-151427.json` | 12,312 | `446263AD52057D307EBB8916C9284CBEACEAEF42528A49CE6ED01BFFC826A3CB` |

两份报告均为 `mode=DRY_RUN`、`status=VALIDATED`。预检使用真实库只读事务，未写业务数据；报告中的 `createdDevices/reusedDevices/createdOpenings/completedOpenings` 均为 0。

## 4. 方案与主数据计划

采用**方案 A**：

- 1 个部门 `DEPT-JG / 教具管理部`；
- 17 个学校仓库，代码 `SCH-01`…`SCH-17`，名称 `学校-<学校>`；
- 1 个物资 `KW-001 / 可旺`，类型 `DEVICE`，固定资产，启用二维码，不跟踪 SN/MAC；
- 9 个管理员账号；
- 195 条设备记录，其中 185 台导入、10 台冻结；
- 17 张期初单；
- 所有设备归属教具管理部；期初完成后为 `IN_STOCK`；
- 东盛 17 台“（兼职）”按空保管人处理；
- 试点 15 台在胜利笕成。

主数据代码固定为：

| 对象 | 代码/名称 |
|---|---|
| 部门 | `DEPT-JG / 教具管理部` |
| 分类 | `CAT-JG / 教具` |
| 品牌 | `BRAND-KW / 可旺` |
| 单位 | `UNIT-TAI / 台`，precision 0 |
| 物资 | `KW-001 / 可旺` |
| 学校仓库 | `SCH-01`…`SCH-17` |

当前库中 2 个物资、2 个仓库、3 个部门均不与上述代码/名称精确匹配，因此计划全部新建；0 冲突。若写入前有人手工创建同代码/名称但内容不同的记录，预检会转为冲突并阻止 apply。

## 5. 保管人缺口

| 真实姓名 | 设备数 | 当前状态 |
|---|---:|---|
| 顾以诗 | 30 | 账号不存在 |
| 王靖淞 | 22 | 账号不存在 |
| 罗丽琼 | 25 | 账号不存在 |
| 赖雨豪 | 22 | 账号不存在 |
| 谢文豪 | 20 | 账号不存在 |
| 黄香云 | 15 | 账号不存在（试点必需） |
| 卢志静 | 15 | 账号不存在 |
| 邱帅 | 12 | 账号不存在 |
| 潘家豪 | 7 | 账号不存在 |
| （兼职） | 17 | 按空保管人，不计入账号缺口 |

匹配规则为“真实姓名完全相等 + 所属部门为 `教具管理部`”，不做模糊匹配，不按用户名/工号匹配。教具管理部内同名多人会标记 `NEW_CUSTODIAN_AMBIGUOUS` 并留空；其他部门同名人员不影响教具管理部内的唯一匹配。导入程序不会自动建号。

## 6. 代码与文件变更

以下为**本阶段涉及的导入相关变更**。仓库中另有与本阶段无关的既有改动（如登录页、设备位置预览、根 README、部署文档等），未由本阶段修改或回退。

### 6.1 导入程序

- `erp/src/main/java/com/haucheng/erp/importer/TeachingAidImportManifest.java`
- `.../importer/TeachingAidManifestReader.java`
- `.../importer/TeachingAidSnapshot.java`
- `.../importer/TeachingAidSnapshotLoader.java`
- `.../importer/TeachingAidReconciler.java`
- `.../importer/TeachingAidImportPlan.java`
- `.../importer/TeachingAidImportReport.java`
- `.../importer/TeachingAidImportProperties.java`
- `.../importer/TeachingAidImportService.java`
- `.../importer/TeachingAidImportException.java`
- `.../importer/TeachingAidAuditService.java`
- `.../importer/TeachingAidImportRunner.java`

### 6.2 实体、Mapper 与迁移

- `erp/src/main/java/com/haucheng/erp/entity/TeachingAidImportBatch.java`（新增）
- `erp/src/main/java/com/haucheng/erp/mapper/TeachingAidAuditMapper.java`（新增）
- `AssetDeviceMapper.java`、`BrandMapper.java`、`CategoryMapper.java`、`DepartmentMapper.java`、`OpeningBalanceMapper.java`、`ProductMapper.java`、`StockMapper.java`、`UnitMapper.java`、`UserMapper.java`（新增精确只读查询）
- `erp/src/main/resources/db/migration/V19__create_teaching_aid_import_audit.sql`（新增，未执行）
- `erp/src/main/resources/application-teaching-aid-import.properties`（新增；无 Web、Flyway 关闭、仅该 profile 启用 runner）

### 6.3 脚本

- `scripts/import-teaching-aid.ps1`（新增；默认 dry-run，apply 需 `-ConfirmApply`；读取 `.env`，拒绝错误 DB URL，UTF-8 JVM 参数）
- `hongyi-erp-import/build_manifest.py`（支持 `HONGYI_SOURCE`，默认源路径）
- `hongyi-erp-import/make_pilot_manifest.py`（新增，确定性生成试点清单）
- `hongyi-erp-import/manifest-pilot.json`（新增）
- `hongyi-erp-import/README.md`（改为 Java CLI 流程，旧脚本标记 LEGACY）
- `hongyi-erp-import/import-erp.ps1`（仅加 LEGACY / REFERENCE ONLY 警告头，不再用于正式导入）

### 6.4 测试

- `erp/src/test/java/com/haucheng/erp/importer/TeachingAidImportServiceTest.java`（新增）
- `.../importer/TeachingAidManifestReaderTest.java`（新增）
- `.../importer/TeachingAidReconcilerTest.java`（新增）
- `erp/src/test/java/com/haucheng/erp/Phase2MySqlRegressionTests.java`（增加 `ERP_MYSQL_TEST=true` 才运行的条件，避免无测试库时整个套件失败）

### 6.5 文档与 SQL

- `docs/TEACHING_AID_IMPORT_RECONCILIATION.md`（新增）
- `docs/TEACHING_AID_IMPORT_RUNBOOK.md`（新增）
- `docs/TEACHING_AID_IMPORT_PHASE1_REPORT.md`（本文件）
- `docs/sql/diagnose-teaching-aid-import.sql`（新增，只读）
- `docs/sql/rollback-v19-teaching-aid-audit.sql`（新增）
- `docs/sql/rollback-teaching-aid-business.sql`（新增，干净试点模板，默认注释）

## 7. 构建与测试

最终命令：

```powershell
cd F:\codexerp\erp
.\mvnw.cmd clean package
```

结果：

| 指标 | 结果 |
|---|---:|
| 测试总数 | 200 |
| 失败 | 0 |
| 错误 | 0 |
| 跳过 | 157（需要 `ERP_MYSQL_TEST=true` 的数据库回归测试） |
| 实际执行 | 43 |
| 导入程序测试 | 14（4 + 4 + 6） |
| 构建结果 | `BUILD SUCCESS` |

说明：157 个跳过项不是导入程序失败；它们在未设置 `ERP_MYSQL_TEST` 时按设计跳过，避免误连真实库。`Phase2MySqlRegressionTests` 本阶段也改为同样条件。导入相关 14 个测试全部执行并通过，覆盖清单校验、严格匹配、同名/跨部门保管人、期初幂等、V19 门禁和失败路径。

最终 jar：

| 项目 | 值 |
|---|---|
| 路径 | `F:\codexerp\erp\target\erp-0.0.1-SNAPSHOT.jar` |
| 大小 | 69,955,033 bytes |
| SHA-256 | `5C9ED4F50D2F4F617BE1BADCFEC5FE7FE689E1A9C0A538FD0C50050D1133DFF7` |
| 构建时间 | 2026-10-22 15:14:16 |
| 部署状态 | 未部署 |

其他关键工件：

| 工件 | 大小 | SHA-256 |
|---|---:|---|
| `V19__create_teaching_aid_import_audit.sql` | 2,354 bytes | `4B9E9BA2B01337F2C7A8D92023C956A7B06882FBA2EE09186BC52B7D2C14F1AA` |
| `scripts/import-teaching-aid.ps1` | 3,333 bytes | `685706A964548AAF23E86ED04933ECAB03D0136665C9E93896E739E4F6E269A2` |

## 8. 备份核验

| 项目 | 结果 |
|---|---|
| 备份文件 | `F:\codexerp\.local\backups\erp-20261022-135947.sql` |
| 大小 | 113,404 bytes |
| SHA-256 | `0D2B795E165054A23EA5DC56B4CB8428F3960A5A449F0D4854BD894DE15092FA` |
| `CREATE TABLE` | 42 |
| `INSERT INTO` | 15 |
| `flyway_schema_history` | 存在 |
| V18 | 存在 |
| V19 | 不存在 |
| `Dump completed on` 完成标记 | 存在 |
| `CREATE DATABASE` | 存在 |
| 恢复演练 | **未执行** |

该备份是首次数据库写入前的基线，已做文件、哈希、表结构/完成标记核验。它包含 `CREATE DATABASE/USE erp`，恢复时必须指向隔离实例，绝不能误连当前目标库。完成 V19 和账号创建后、试点 apply 前，应再生成并核验一份新的全量备份。

## 9. 迁移、导入与回滚步骤

完整命令见 `F:\codexerp\docs\TEACHING_AID_IMPORT_RUNBOOK.md`，摘要如下：

1. **审批**：分别批准 V19 迁移、试点 apply、全量 apply；未批准只能 dry-run。
2. **确认目标**：`flyway:info` 确认 V18；确认 3307 确实映射到目标 ERP；确认 apply 操作员具有 `ALL` 数据范围。
3. **备份**：当前 13:59 备份作为首次写入前基线；完成 V19/账号后再建新备份。
4. **组织/账号**：先创建 `DEPT-JG / 教具管理部`，再创建 9 个账号；真实姓名必须完全一致；不自动建号。
5. **V19**：`cd F:\codexerp\erp; .\mvnw.cmd flyway:migrate`，确认 V19 Success、表数 44、业务数据仍为 0。
6. **再备份**：V19/账号完成后、试点 apply 前生成新全量备份。
7. **预检**：全量和试点 dry-run 均须 `VALIDATED`、冲突 0；账号就绪后 `unresolved=0`、`blank=17`。
8. **试点 apply**：使用 `manifest-pilot.json` 和 `-Apply -ConfirmApply`；默认不允许空保管人。
9. **试点验收**：15 台设备、1 张期初、库存 15、保管人/学校/编号逐台一致；业务方签字。
10. **全量 apply**：再备份，全量 dry-run 预期 `existing=15`、`new=170`；apply 后设备 185、期初 17、库存 185。
11. **全量验收**：设备无空仓库、库存/期初无差异、审计批次可追溯。
12. **回滚**：首选整库恢复；V19 通常保留；外科回滚只适用于干净试点，且诊断全部为 0。

## 10. 未决事项与风险

| 事项 | 现状/影响 | 需要谁确认 |
|---|---|---|
| 10 个异常编号 | 冻结；不核对就无法导入这 10 台 | 业务/实物核对人 |
| 9 个管理员账号 | 未创建；168 台设备保管人无法解析 | 系统管理员/业务负责人 |
| 部门 `DEPT-JG / 教具管理部` | 不存在；必须先建部门再建账号 | 系统管理员 |
| 168 台空保管人策略 | 默认 apply 拒绝；是否允许留空未批准 | 业务负责人/审批人 |
| `P5_*` 回归数据 | 仍在库中；处置未确认；不得未备份删除 | 系统管理员/DBA |
| 3307→目标库映射 | 服务端自报 3306，未用 Docker CLI 独立确认 | 网络/运维 |
| 备份恢复演练 | 未执行；仅完成文件和哈希核验 | DBA/审批人 |
| V19 迁移 | 未执行；apply 会检查 V19 表 | 审批人 |
| 试点范围与顺序 | 建议先试点 15 台；是否直接全量未批准 | 业务负责人 |
| apply 操作员权限 | 需要 `ALL` 数据范围；`admin` 是否满足需确认 | 系统管理员 |
| 部署 | 未部署；本阶段不涉及生产发布 | 变更负责人 |

### 关键风险

- **不能把“无冲突”理解为“可立即写入”**：168 台设备的保管人仍未解析，默认 apply 会拒绝。
- **端口映射未独立确认**：3307 可能是代理/容器映射；写错实例的后果不可接受。
- **备份未做恢复演练**：文件可读不等于可恢复；正式写入前需确认接受风险或完成隔离演练。
- **`P5_*` 数据**：测试数据与正式导入共存可能导致查询/统计混淆；删除必须单独审批和备份。
- **外科回滚未在目标库执行/验证**：只作为干净试点的受控模板；任何后续业务存在时一律整库恢复。

## 11. 审批检查表

| 检查项 | 状态 |
|---|---|
| 源文件/清单哈希已核对 | 已完成 |
| 真实库只读对账 | 已完成，0 冲突 |
| 自动化测试/构建 | 已完成，200 tests / 0 failures |
| 备份文件核验 | 已完成 |
| 备份恢复演练 | 未完成 |
| 10 个异常编号确认 | 未完成 |
| 部门/9 个账号创建 | 未完成 |
| 空保管人策略批准 | 未完成 |
| `P5_*` 处置确认 | 未完成 |
| 端口映射确认 | 未完成 |
| V19 迁移批准 | 未完成 |
| 试点 apply 批准 | 未完成 |
| 全量 apply 批准 | 未完成 |
| 部署批准 | 未完成 |

## 12. 结论与建议

第一阶段已经完成代码、构建、只读对账和备份核验；全量/试点 dry-run 均为 `VALIDATED`，数据冲突为 0。当前**不具备正式写入条件**，原因不是代码或对账失败，而是业务前置条件（10 个异常编号、9 个账号、空保管人策略、`P5_*` 处置）和运维前置条件（端口映射、恢复演练、V19/apply 审批）尚未闭环。

建议下一步：

1. 业务方先确认 10 个异常编号和 168 台空保管人策略；
2. 系统管理员创建 `DEPT-JG / 教具管理部` 和 9 个账号；
3. DBA/运维确认 3307 映射并完成或书面接受恢复演练；
4. 审批 V19，执行迁移并重新备份；
5. 先做胜利笕成 15 台试点，逐台验收后再全量；
6. 试点/全量每一步都保留报告、哈希和审批记录，不跳过 dry-run。

在以上事项完成并取得明确批准前，不应执行 `-Apply`、`flyway:migrate` 或部署。
