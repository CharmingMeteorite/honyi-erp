# ERP 现实适配环境就绪度与只读对账方案

审计日期：2026-10-21。范围：本地仓库配置、运维文档、备份文件元数据/结构标记和源码静态检查。没有连接 MySQL 或 MinIO，没有启动/停止容器，没有执行备份、恢复、迁移或业务导入。敏感配置值、连接地址和业务数据均未写入本文。

## 1. 本轮工作区基线

- 分支：`feature/ui-premium-redesign`。
- 本轮开始时 `git status --short` 显示以下已有工作区差异，均保留：修改的 `README.md`、`docs/deployment-guide.md`、`erp-vue/src/views/LoginView.vue`、`erp/src/main/java/com/haucheng/erp/controller/AssetDeviceController.java`、`erp/src/test/java/com/haucheng/erp/Phase2MySqlRegressionTests.java`；未跟踪的基线报告、数据映射报告、设备位置预检 Service/VO/测试、构建脚本及原始 Excel。
- 已确认上一阶段文件仍存在：`docs/ERP_REAL_ADAPTATION_BASELINE.md`、`docs/ERP_REAL_DATA_MAPPING.md`、设备位置预检 Controller/Service/VO 和 `DeviceLocationPreviewServiceTest.java`。
- 本阶段只新增本报告，不覆盖或清理已有文件，不创建 Git commit。原始 Excel 仍为未跟踪文件。

## 2. 环境配置调查

| 环境/组件 | 仓库内证据 | 就绪判断 |
|---|---|---|
| 本地/开发应用 | 根目录存在未纳入 Git 跟踪的 `.env`，数据库 URL、用户名/密码键和 MinIO endpoint、bucket、访问密钥键均有非空配置；本文不读取或复述值。`application.properties` 默认 profile 为 `dev`，数据库、Flyway、MinIO 值从环境变量读取。当前 `.env` 未显式设置 `SPRING_PROFILES_ACTIVE`。 | 只能确认本机有配置文本，不能证明当前运行进程使用它、服务在线或目标属于开发环境。配置中的 DB 与 MinIO 地址均属于私网地址类别，资源所有者/用途未核实。 |
| 测试 | `erp/src/test/resources/application.properties` 使用内存 H2，关闭 Flyway，凭据为空，适用于不依赖外部服务的测试。但多项 `*MySqlRegressionTests` 使用 `@SpringBootTest` 和 `${DB_URL}`；`Phase2MySqlRegressionTests` 未见 `ERP_MYSQL_TEST` 环境门控，使用 `@Transactional`，测试内仍有插入/更新调用。 | H2 单元测试配置不等于 MySQL/MinIO 隔离环境。不得运行默认全套 Spring Boot 测试；即使测试事务通常回滚，也不能把它视为对未知目标无写入风险。 |
| 生产 | `application-prod.properties` 主要配置日志；`erp/src/main/resources/application.properties` 及 `scripts/build-release.ps1` 依赖外部配置。仓库只有 `.env.release.example` 模板，没有可核验的实际生产配置、实例或运行状态。 | 生产目标、DB、MinIO、对象卷和网络边界均未验证。 |
| Docker Compose | `docker/docker-compose.yml` 只声明 `mysql:8.4` 服务，默认数据库名为 `erp`，使用命名卷 `erp_mysql_data`，并发布 MySQL 端口；没有 ERP 应用或 MinIO 服务。根 `.env` 中的 DB 主机不是 Compose 服务别名 `mysql`。 | 不能据此证明本机 MySQL 容器正在运行、`.env` 指向它、命名卷与生产卷独立，或 Compose 项目名/宿主机存储独立。当前没有 Docker CLI，无法读取 Compose 运行状态或卷挂载。 |
| MinIO | `.env` 有配置 endpoint、bucket 和访问密钥键。仓库 Compose 没有 MinIO 服务。`docs/minio-backup-restore.md` 称开发配置指向现有服务的 ERP 专属 bucket，同时明确不能推断 MinIO 宿主目录/卷/快照。 | 不能证明存在独立测试 MinIO 实例、测试 bucket、对象版本或独立存储卷。ERP bucket 名称独立不等于实例/卷隔离。 |

### 隔离判定

**结论：隔离未证实。** 当前没有足够证据证明测试 MySQL 实例及其卷、MinIO 实例、bucket 及对象卷与生产资源相互独立。数据库名、profile、配置文件或 bucket 名不同都不足以满足隔离标准。私网地址只说明地址类别，不说明资源归属。没有验证网络 ACL、云/虚拟机项目、Docker volume 实际挂载或账号授权范围。

`docker compose -f docker/docker-compose.yml ps --format json` 与针对 `erp-mysql` 的 `docker inspect` 均因当前环境找不到 `docker` 命令而未能执行。没有连接配置中的 DB/MinIO，也没有尝试应用健康检查。

## 3. MySQL 与 MinIO 备份恢复就绪度

### MySQL

仓库有 `scripts/backup-mysql.ps1`。静态检查显示它读取根 `.env` 补充进程环境变量，调用 `mysqldump` 导出 `erp`，使用 `--single-transaction --quick` 等选项；只有导出成功、文件达到最小大小且含 Flyway 历史与完成标记后才改为正式 `.sql` 文件，并计算 SHA-256。它没有证明源环境身份，不配置定时、加密离线副本、保留期或告警；备份成功条件不等于可恢复。

`.local/backups` 中有 4 份 SQL 文件。仅读取文件名、长度、修改时间、SHA-256 和不含业务行的结构标记；四份均有 Flyway 历史标记和 `Dump completed on` 标记：

| 文件 | 文件时间（本机） | 大小 | 结构标记 |
|---|---:|---:|---|
| `erp-pre-phase8-20261014-105710.sql` | 2026-10-14 10:57:11 | 75,068 bytes | 有完成/Flyway 标记；未发现 `CREATE DATABASE` 或 `USE` |
| `erp-pre-phase9-20261014-153044.sql` | 2026-10-14 15:30:46 | 102,397 bytes | 有完成/Flyway 标记；未发现 `CREATE DATABASE` 或 `USE` |
| `erp_pre_phase10c_20261015_103812.sql` | 2026-10-15 10:38:13 | 105,011 bytes | 有完成/Flyway 标记；未发现 `CREATE DATABASE` 或 `USE` |
| `erp-20261015-115750.sql` | 2026-10-15 11:57:51 | 110,040 bytes | 有完成/Flyway 标记；含 `CREATE DATABASE` 和 `USE`，恢复时会选择 dump 内数据库 |

以上时间是文件系统时间，不是经数据库确认的快照时间。计算出的哈希没有与受信任的外部清单或签名核对。文件来源环境、是否含最新业务状态、表引擎/DDL 一致性均待验证。最新文件距审计日约六天，不能视为当前备份。

`docs/database-backup-restore.md` 明确要求先在独立 MySQL 实例恢复，并提示含 `CREATE DATABASE/USE` 的 dump 不能靠命令行指定另一个 schema 来隔离；文档也说明没有独立恢复实例、未做恢复演练。**本轮未运行备份脚本或恢复命令。**

### MinIO 与跨存储一致性

仓库有 `docs/minio-backup-restore.md`，描述了按时间点协调数据库与对象恢复、对照附件大小/SHA-256 的检查方法；在仓库文件和已检查运维文档中未发现 MinIO 备份脚本、备份对象清单、可验证的对象快照/版本记录、独立测试 bucket 或存储卷信息。文档称当前没有已验证的对象恢复演练。没有找到能与上述任一 MySQL dump 对应的 MinIO 备份时间点；外部存储位置未检查。

因此，MySQL 文件的结构标记不能证明附件对象可恢复，也不能证明数据库与对象时间一致。备份保留、离机/加密副本、MinIO 版本策略、自动化调度、失败告警和恢复所需账号权限均待运维方提供证据。

### 隔离恢复演练方案（尚未执行）

1. **选择来源。** 先由数据/运维负责人确认数据库 dump 的环境、业务截止时间、可信 SHA-256、Flyway 版本及匹配的 MinIO 对象备份。当前最新候选文件为 `erp-20261015-115750.sql`（2026-10-15 11:57:51），但其源环境与数据截止时间未证实，且没有匹配 MinIO 快照，故目前不具备恢复资格。
2. **准备目标。** 使用单独受控的测试 VM/项目和管理员账号，创建新 MySQL 实例及独立数据卷、独立 MinIO 实例及独立对象卷/新测试 bucket。通过网络策略阻断到生产 DB/MinIO 的出站连接；用资源 ID、挂载信息、网络策略和账号权限记录证明目标归属。不得复用当前 Compose 卷或 `.env`。
3. **恢复前检查。** 双人复核目标资源 ID、主机/卷、bucket、网络策略和临时凭据；对备份与可信清单比对 SHA-256，检查完成标记、Flyway 历史、容量、版本兼容和目标库名行为。遇到目标归属不明、checksum 不符、缺少同时间点对象备份、存在生产可达路径或 dump 会选中未隔离库时立即中止。
4. **执行恢复。** 由获授权运维人员在隔离网络中先恢复匹配时间点的对象到全新测试 bucket，再将 MySQL dump 导入全新测试实例。对于含 `CREATE DATABASE/USE` 的文件，必须隔离整个实例/主机并验证 SQL 目标，不能只更换连接参数或 schema。使用临时最小权限凭据，不使用应用开发 `.env` 或生产配置。
5. **恢复后核对。** 在隔离实例核验库名、Flyway 版本/成功状态/checksum、核心表数量及外键关联；用同一版本应用执行 Flyway validate（不得 repair），先不启用任何写业务。对 `sys_attachments` 中应存在的对象按 key、大小、SHA-256 核对测试 bucket；同时列出 bucket 中无元数据对象及元数据缺失对象，人工判定，不自动删除。记录错误、数据缺口、恢复耗时及 RPO/RTO。
6. **失败与清理。** 任何核验失败都保留日志、哈希和目标快照并停止后续应用/导入测试。演练验收并获负责人批准后，只清理有明确隔离资源 ID 的临时实例/卷/bucket，撤销临时凭据；不得使用宽泛匹配或清理共享资源。

**可执行前提仍缺少：** 隔离资源及其归属证据、匹配 MinIO 备份、可信 checksum 清单、恢复权限、跨存储时间点确认和成功演练记录。满足这些条件前，本方案只是步骤说明，不是恢复验证结论。

## 4. 设备台账只读对账设计

### 数据口径与可用模型

Excel 只有序号、产品名称、编号、管理人员、存放位置；没有快照日期、变更事件、设备状态、采购/库存交易或审批信息。因此只能作为某时间点当前位置快照候选。文件修改时间不得冒充业务截止日期；先要求业务负责人确认截止日期、覆盖范围、在用/报废/外借口径、是否每行代表一件设备及设备产权。

源码与迁移显示：`asset_devices` 是单件设备记录，`device_code` 唯一，另有可空且唯一的 `serial_number`、`asset_no`；设备关联 `md_products`，并可关联 `sys_user` 的使用人/保管人、内部 `sys_department`、`wh_warehouses`。`location_id` 是预留列，没有地点实体/外键或地点变更历史。库存表是仓库+产品数量汇总，不能从这份快照生成库存流水。学校不能自动当内部部门或仓库；管理人员姓名也不能单独确定唯一账号。

可查表、字段和既有业务校验的源码证据见 `docs/ERP_REAL_DATA_MAPPING.md`；相关 Mapper 为 `AssetDeviceMapper`、`ProductMapper`、`UserMapper`、`WarehouseMapper`、`DepartmentMapper`。本轮没有调用 Mapper，也没有数据库连接凭据的使用授权。

### 对账规则

1. **确认源口径和映射。** 业务方先确认产品 `可旺` 的主档身份、设备编号语义、人员身份/部门、学校标准名与地点粒度、源快照日期和状态范围。未映射项不能进入自动匹配。
2. **精确身份检查。** 经签认的源编号与 `device_code`、`serial_number`、`asset_no` 分列做原值精确匹配。若命中，比较已确认的产品、责任人、部门、位置、设备状态和历史；编号命中但字段不同列为“编号相同、业务属性冲突”，不覆盖。
3. **候选匹配单列。** 对首尾空白、大小写、数字/文本单元格显示差异、前导零和内部空格生成候选冲突报告。候选只用于人工查证，不能成为身份确认或写入键。Excel 第 18 行内部空格、第 58 行末尾空白单独列出并保留原始行号/值，不自动规范化。
4. **分类结果。** 输出：完全匹配且属性一致；编号匹配但属性不一致；可能因空白/类型/大小写转换匹配；ERP 中可能缺少；ERP 有而台账无；源内重复/疑似同件；产品/人员/地点无法映射；身份不确定。ERP-only 记录只有在业务确认源覆盖范围和状态口径后才可解释为差异。
5. **只读执行保护。** 仅在获批的隔离副本上用 SELECT-only 账号查询，限制到相关主档/设备列，不导出密码摘要、附件内容或完整真实清单。正式查询输出按类别汇总数量，并以 Excel 行号和脱敏差异码定位；完整编号、姓名、学校名称仅在受控系统内供授权人员审阅。保留查询版本、执行人、数据库快照 ID、时间和结果哈希。

当前执行结果为**未对账**：隔离 DB 未证实，且未获准连接配置目标。没有实际数据库中的设备数量、精确匹配数、冲突数、缺失数或人员/地点映射结论。

## 5. 位置工作簿预检接口安全复核

| 检查项 | 源码证据与判断 |
|---|---|
| 持久化边界 | `AssetDeviceController.previewLocationWorkbook` 只调用 `DeviceLocationPreviewService.preview`。Service 不注入 Mapper、MinIO 或文件服务；只读取上传字节、内存解析和返回摘要/行问题，不执行数据库、对象存储、日志文件或本地文件写入。源码级调用链支持“预检不持久化”；本轮没有启动应用做动态拦截验证。 |
| 文件/行限制 | Service 在解析前检查非空、`.xlsx` 后缀和 5 MiB；解析后限制工作表行数 10,000、有效记录 5,000，固定唯一工作表/表头，拒绝额外列/公式并捕获 `IOException`/`POIXMLException` 为业务错误。`application.properties` 的全局 multipart 上限为 20 MiB/请求 21 MiB，上传解析器先于 Service 处理请求；因此上传流量/临时存储上限大于 Service 的 5 MiB 上限。 |
| XLSX 解析资源 | 使用 Apache POI 5.4.1 `XSSFWorkbook` 将 workbook 建成内存对象；源码没有显式设置 `ZipSecureFile` entry/展开大小/条目数预算。当前没有通过运行时依赖检查确认 POI 默认 ZIP 安全阈值，也没有高压缩比、畸形包或并发上传测试。行数上限是在 workbook 创建后检查，不能单独防止解析阶段的展开/CPU/内存压力。5 MiB、20 MiB 上传界限及 POI 自带保护提供一定边界，但不足以据此宣称对恶意 XLSX 的资源消耗已充分验证。 |
| 异常边界 | `.xlsx` 扩展名不是内容类型验证；实际解析由 POI 执行。已处理常见 IO/OOXML 解析异常，未覆盖/测试所有非法 ZIP/XML 的运行时异常路径。任何资源耗尽错误都不应尝试捕获后继续运行。 |
| 权限 | Controller 类级是 `system.device.view`，方法级是 `system.device.create`。`AuthInterceptor` 先读方法注解，只有方法没有注解时才用类注解；故该方法实际校验 `system.device.create`，不是同时要求两项。它沿用现有建档权限，没有改变权限语义；实际角色分配未核实。 |
| 自动化测试 | `DeviceLocationPreviewServiceTest` 的 5 项使用合成 XLSX，覆盖空白行、必填缺失、数字/文本编号、重复/格式、表头/工作表和非 xlsx 拒绝；不覆盖恶意 ZIP、并发资源、HTTP 权限、数据库/MinIO 未写入的集成断言。 |

**最小后续加固建议：** 在确认 POI 5.4.1 实际 ZIP 限制和项目其他 POI 使用方式后，为上传解析制定明确的 entry 展开字节/条目数预算（评估 `ZipSecureFile` 静态全局配置影响），并限制同一时刻解析数或按入口限流；补合成高压缩比/畸形 OOXML 测试。不要仅依赖 `getLastRowNum()`。若采用流式解析，先验证公式、单元格类型和行号信息仍可完整保留。为 HTTP 集成测试提供显式隔离 profile、独立 DB/MinIO 目标指纹和断言，禁止默认加载根 `.env`。

## 6. 下一步可做与必须等待的操作

**当前可做：** 静态源码/配置审查；对 `DeviceLocationPreviewServiceTest` 运行单元测试；在不展示业务行的前提下读取本地备份元数据/结构标记；准备只读 SQL 设计和脱敏报告格式。

**等待隔离与授权后才能做：** 连接测试 MySQL 做只读对账；连接测试 MinIO 列举对象；备份新快照；启动任何容器或应用；数据库/对象恢复演练；MySQL/MinIO 集成测试；执行迁移或导入。全套 Maven/SpringBootTest 也必须先隔离，因为 `Phase2MySqlRegressionTests` 使用环境变量 DB 目标并含写调用。

### 进入隔离试导入前的顺序

1. 运维提供独立测试 DB 实例/卷、MinIO 实例/bucket/对象卷和生产网络阻断的可核验证据，并指定测试凭据和资源负责人。
2. 确认配套 MySQL 与 MinIO 备份来源、时间点、可信校验和；在独立资源完成恢复演练并形成核对记录。
3. 业务方确认台账截止时间、覆盖/状态口径、编号身份、产品、人员与 17 个地点的标准映射及冲突处理人。
4. 使用 SELECT-only 权限在隔离恢复副本做脱敏只读对账，签认分类数量和逐项冲突。
5. 根据映射差距再实现隔离导入；导入前具备批次/行级审计、事务与幂等、失败重试、重复执行保护、结果对账和恢复演练。验收要求源有效行数可分解为新增、一致跳过、明确忽略和待处理/失败，零静默丢行、零未授权库存/财务/审批变化。

## 7. 本轮命令与验证

- `git -c safe.directory=F:/codexerp branch --show-current`：`feature/ui-premium-redesign`。
- `git -c safe.directory=F:/codexerp status --short`、`git -c safe.directory=F:/codexerp diff --stat`：记录并保留本轮开始前工作区差异。
- `rg --files` 与针对配置、权限、测试、POI 的 `rg -n`：确认仓库文件及源码声明；读取 `.env` 时只输出配置键/状态，不输出值。
- 只读 PowerShell 检查：配置键是否非空/为占位引用、MySQL 端点类别（不打印主机）、备份文件长度/文件时间/SHA-256 和完成标记。
- `docker compose ... ps`、`docker inspect ...`：未执行成功，环境没有 `docker` 命令；没有容器操作。
- 在 `erp/` 下使用已缓存 Maven 3.9.16 执行 `mvn -Dtest=DeviceLocationPreviewServiceTest test`：5 tests、0 failures、0 errors、0 skipped，BUILD SUCCESS。没有运行全套 Maven/SpringBootTest。
- 尝试用 `javap` 读取 Apache POI 5.4.1 `ZipSecureFile` 默认值，但当前 shell 找不到 `javap`，故默认 ZIP 阈值未能在本机独立确认；源码也没有显式覆盖这些默认值。
- 未运行任何连接 DB/MinIO、备份、恢复、迁移、应用健康检查或 MySQL 集成测试的命令。
- `git diff --check` 在文档编辑后执行，通过；另对本未跟踪报告逐行检查尾随空白，通过（新文件尚未纳入 Git diff）。

