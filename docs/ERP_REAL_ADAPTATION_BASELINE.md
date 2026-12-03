# ERP 现实适配：第一阶段只读基线审计

审计基准日：2026-10-21
审计范围：当前工作区源码、迁移脚本、项目文档、Git 元数据、既有测试报告及配置项是否存在。
安全边界：本轮未连接数据库或对象存储，未执行应用、测试、构建、迁移、部署、服务重启或数据操作；唯一新增内容是本报告。

## 结论摘要

- 项目已具备物资主数据、仓库库存、设备台账、入出库、领用、盘点、维修/保修/换货、二维码、报表、附件和通知等可识别的业务实现。源码和迁移已发展到 Phase 10C，V18；这证明接口和代码存在，不等同于本轮完成了真实业务验收。
- 核心库存/单据流程已有事务、行锁、版本字段、唯一约束、设备占用和操作流水等防护。历史测试报告也记载过 MySQL/MinIO 集成测试，但本轮没有重新执行或检查线上数据。
- 最大运行风险是数据库和 MinIO 的备份恢复没有形成经演练的运营闭环。其后优先关注审批人分离、附件跨 MySQL/MinIO 故障恢复、登录失败防护和读取/导出审计。
- 当前环境是否健康、现存数据是否满足业务约束、实际部署配置是否仍有效，均未由本轮运行验证。

### 证据等级

- **源码确认**：当前工作区代码、配置模板或迁移脚本能直接证明的行为。
- **文档/历史记录**：项目文档记录的既往验证，不代表审计当天仍成立。
- **待验证**：需要实际环境、业务政策或受控故障演练才能确认。

## 仓库与审计范围

- 分支：`feature/ui-premium-redesign`。
- HEAD：`45a1e2f`（`style(ui): shape login logo as brand tag`），与该分支远端跟踪引用一致；最近提交集中于 UI 样式调整。
- 审计开始时已有工作区改动：`README.md`、`docs/deployment-guide.md`、`erp-vue/src/views/LoginView.vue`、`erp/src/test/java/com/haucheng/erp/Phase2MySqlRegressionTests.java`；已有未跟踪文件：`scripts/build-and-run.cmd`、`scripts/build-and-run.ps1`。这些改动均属于审计前状态，本报告不覆盖或清理它们。
- 审计开始时 `git diff --check` 未报告空白错误。
- 阅读了 `AGENTS.md`、`README.md`、`docs/coding-conventions.md`、`docs/reference-code.md`，以及部署、数据库/MinIO 备份恢复、Phase 3–10D、库存、领用、设备、盘点、服务单、二维码、报表、附件、通知、权限相关文档。以 ERP 当前实现为业务证据；`ems/`、`ems-vue/` 仅作规范指定的风格参考，不作为 ERP 业务依据。

## 架构与当前状态

### 技术架构

| 层 | 当前实现 | 证据 |
|---|---|---|
| 后端 | Java 17、Spring Boot 4.1.1、Spring MVC、MyBatis 注解 Mapper、Jakarta Validation、Lombok | `erp/pom.xml`、`erp/src/main/java/com/haucheng/erp/` |
| 数据库 | MySQL 8、InnoDB/utf8mb4 设计、Flyway V1–V18；配置要求外部 `DB_URL`/账号/密码 | `erp/src/main/resources/application.properties`、`erp/src/main/resources/db/migration/` |
| 前端 | Vue 3、JavaScript、Vite、Vue Router、Element Plus；请求封装使用原生 `fetch` | `erp-vue/package.json`、`erp-vue/src/lib/api.js` |
| 部署 | Vue `dist` 打入 Spring Boot 可执行 JAR；同源 API；MySQL、MinIO、密钥置于 JAR 外 | `erp/pom.xml`、`docs/deployment-guide.md` |
| 对象存储 | 私有 MinIO；MySQL 保存附件元数据，对象单独存储 | `MinioObjectStorageService`、V18、`docs/attachment-management.md` |
| 规模 | 26 个 Controller、26 个 Service、26 个 Mapper、23 个 Entity；前端路由覆盖系统、主数据、库存、设备、报表等页面 | 后端各包、`erp-vue/src/router/index.js` |

### 运行状态

- **当前健康状态：待验证。** 本轮没有探测本机或服务器 HTTP 健康端点，也没有查询数据库、MinIO、容器或服务进程状态。
- `docs/phase10d-verification.md` 记录了 2026-10-15 至 2026-10-16 的历史验证，包括指定 MySQL/MinIO 上 readiness 成功，以及后来经授权部署到 1Panel `erp` 容器。该记录仅说明当时状态，不能据此声称审计日仍运行正常。
- `/health` 和 `/health/live` 只返回 `UP`；`/health/ready` 才检查 `SELECT 1` 和 MinIO bucket 可用性。部署监控应使用 readiness 判断依赖状态（`HealthController.java:18-30`）。

## 已实现模块及证据

下表说明当前源码/文档可确认的实现，不表示本轮进行了端到端业务验收。

| 模块 | 后端接口/证据 | 前端/流程证据 | 状态判断 |
|---|---|---|---|
| 登录、用户、部门、角色、权限、操作日志 | `/api/auth`、`/api/system/users`、`departments`、`roles`、`permissions`；`AuthService`、`UserService`、`RoleService` | `/login`、系统管理页面；Bearer Token、BCrypt、服务端仅保存 Token 摘要 | 已实现；当前账号/权限配置待验证 |
| 分类、单位、品牌、物资 | `/api/master-data/categories|units|brands|products` | `/master-data/*` | 已实现基础资料维护和物资引用校验 |
| 仓库、库存、流水、期初余额 | `/api/system/warehouses`、`/api/inventory` | `/system/warehouses`、`/inventory/stocks`、`ledgers`、`openings` | 已实现；真实余额正确性未核对 |
| 设备资产 | `/api/assets/devices` | `/assets/devices` | 已实现设备状态、部门/使用人、历史和库存关联 |
| 入库、出库 | `/api/inventory/inbounds`、`/api/inventory/outbounds` | `/inventory/inbounds`、`/inventory/outbounds` | 已实现草稿、提交、审批、执行等单据流程 |
| 领用申请 | `/api/apply/requisitions` | `/apply/requisitions` | 已实现申请、审批、仓库发放和设备占用；文档注明没有禁止申请人审批本人单据的规则 |
| 库存盘点 | `/api/inventory/stocktakes` | `/inventory/stocktakes` | 已实现快照、实盘差异和调整历史；数据准确性仍需真实盘点验证 |
| 维修、保修、换货 | `/api/assets/repairs|warranties|exchanges` | `/assets/repairs|warranties|exchanges` | 已实现独立单据与设备/库存联动 |
| 二维码 | `/api/assets/qr` | `/assets/qr` | 已实现不透明令牌二维码和登录后查询；打印机/设备扫码效果未在本轮验证 |
| 仪表盘、综合查询、报表 | `/api/dashboard/summary`、`/api/query`、`/api/reports/{type}`、`export` | `/`、`/query`、`/reports` | 已实现只读统计、统一查询及 Excel 导出；报表业务口径需业务方确认 |
| 附件、通知 | `/api/attachments`、`/api/notifications` | 业务页面附件入口、`/notifications` | 已实现 MySQL 元数据、MinIO 对象和持久化站内通知 |

### 当前代码范围未发现的能力

以下仅表示未在当前接口、迁移及路由范围发现，不代表缺陷；是否需要应由真实业务需求定义：供应商/采购订单和收货对账、通用多级审批/委托、与外部财务或采购平台集成、自动化备份调度与告警、附件恶意软件扫描、后台对象一致性修复、浏览器端到端测试及独立 lint 门禁。领用/入出库已有单阶段审批，不应误解为通用审批引擎。

## 数据库结构、实体与业务关联

### 迁移基线

- 源码包含按顺序编号的 Flyway `V1` 至 `V18`，配置 `spring.flyway.enabled=true`、`baseline-on-migrate=false`、`validate-on-migrate=true`；启动时可能校验并应用待执行迁移。本轮未启动应用，因此没有运行迁移。
- 迁移覆盖的核心表：
  - 身份与权限：`sys_user`、`sys_access_token`、`sys_department`、`sys_role`、`sys_permission`、`sys_user_role`、`sys_role_permission`、`sys_operation_log`。
  - 主数据与设备：`md_categories`、`md_units`、`md_brands`、`md_products`、`asset_devices`、`asset_device_history`。
  - 仓库与库存：`wh_warehouses`、`inv_stocks`、`inv_stock_ledgers`、`inv_opening_balances`、`inv_opening_balance_items`、`inv_opening_balance_devices`。
  - 流程单据：`inv_inbound_orders/items/devices`、`inv_outbound_orders/items/devices`、`inv_order_device_claims`、`apply_requisitions/items/devices`、`inv_stocktakes/items/device_checks`。
  - 资产服务：`asset_repair_orders`、`asset_warranty_orders`、`asset_exchange_orders`、`asset_exchange_devices`、`asset_service_requests`。
  - 扩展：`sys_qr_tokens`、`sys_attachments`、`sys_notifications`。
- 上述清单来自 migration DDL，不代表审计当天数据库的实际表、版本或数据状态。`docs/phase10d-verification.md` 历史记录曾确认 MySQL 8.0.46、18 条成功迁移、当前 V18；需在获授权的目标环境重新核验。

### 关键关系与约束

- 物资关联分类、单位、品牌；设备关联物资、可选部门/使用人/保管人、仓库/库位。
- 仓库库存按仓库与物资存量；库存流水记录业务变化。入出库、领用和盘点关联单据明细、设备和仓库。
- V10/V11 让正式单据共享 `inv_order_device_claims`，用设备主键占用避免设备被多个正式单据同时认领；同单明细和设备有唯一键及外键。
- 入库/出库/领用/盘点单据具有状态、`version`、`client_request_id`、创建者/审批者/执行者及 `request_id` 字段；迁移定义状态、数量、外键和唯一约束。服务层使用事务、`SELECT ... FOR UPDATE`、版本核验及数量条件更新。
- V18 附件表以 `(uploader_user_id, client_request_id)` 唯一、存 SHA-256/大小/对象键/状态；通知以 `(event_key, recipient_user_id)` 唯一。
- 数据库设计有较多约束，但源代码静态检查不能证明生产数据无孤儿记录、数量与设备实物一致、或索引/锁在实际规模下满足性能要求。

### 数据依赖与初始化

- `application.properties` 没有数据库本地默认 URL；启动必须注入 DB 配置。根目录 `.env` 存在，审计只确认 DB/MinIO 相关键有配置，不读取或输出值；管理员 seed 凭据键未配置。样例文件为占位值。
- `README.md` 和数据库 Runbook 指定过开发库 `192.168.1.247:3307/erp`；这是文档中的开发目标，不是本轮连接或生产目标确认。
- 数据初始化通过可选 `ERP_SEED_ADMIN_*` 配置，而非迁移内固定业务数据。除权限角色等迁移 seed 外，未发现用于真实业务数据的导入脚本；实际库是否已有数据及其质量待验证。

## 核心业务流程与接口对应

| 流程 | API | 主要状态/数据变化 | 一致性措施及边界 |
|---|---|---|---|
| 入库/出库 | `POST /api/inventory/inbounds|outbounds`，随后 `/{id}/submit`、`approve|reject`、`complete` 等 | 草稿 → 待审批 → 已批准/拒绝 → 完成；执行更新库存、设备、流水 | 服务事务、单据/仓库/产品/库存/设备锁、状态与 `version` 检查；设备认领共用唯一约束。审批本人隔离规则未实现 |
| 领用 | `POST /api/apply/requisitions`，随后 `/{id}/submit`、`approve|reject`、`issue`、`cancel` | 申请快照申请人部门；审批只改单据，发放才减少库存/转移设备并写历史 | 事务和锁、申请人所有权、SELF 范围限制、设备认领；无自我审批规则；QUANTITY 申请不预留数量，发放时才检查可用量 |
| 盘点 | `/api/inventory/stocktakes` 创建、提交、录入实盘、确认差异 | 提交时保存账面快照；确认时调整数量库存/设备状态并记流水/历史 | 锁定单据、库存及设备，检查版本和设备数量一致；需实地盘点确认账面与实物 |
| 维修/保修/换货 | `/api/assets/repairs|warranties|exchanges` | 独立服务单关联设备，按状态完成维修/保修/换货处理 | 事务、设备/库存锁、服务单请求与通知；现场流程、角色分工和设备规则仍需业务验收 |
| 附件 | `/api/attachments` 上传、列表、下载、删除 | 元数据在 MySQL，对象在私有 MinIO；删除状态有 `READY`、`DELETE_PENDING`、`DELETED` | 权限及业务范围检查、大小/类型/摘要校验、上传请求键；DB 事务不能原子涵盖对象存储，补偿失败需人工或新增修复流程 |
| 通知 | `/api/notifications` | 面向用户保存通知、已读状态；由业务处理结果触发 | 数据库事件键和接收人唯一；本轮未验证并发事件下的投递与读写体验 |

前端路由权限主要在 `erp-vue/src/router/index.js` 检查；请求经 `erp-vue/src/lib/api.js` 使用同源 `/api`。前端路由/按钮控制只改善界面，服务端 `AuthInterceptor`、`@RequirePermission` 和各 Service 数据范围才是访问控制边界。

## 权限、异常、事务与日志

### 权限与数据范围

- 用户拥有角色/权限，`AuthInterceptor` 从 Bearer Token 解析用户并检查 Controller/方法上的 `@RequirePermission`；缺 token 返回 401，权限不符返回 403（`auth/AuthInterceptor.java:19-40`）。服务端 Token 为随机值、库内保存 SHA-256 摘要；密码通过 BCrypt 校验（`service/AuthService.java:37-51`）。
- 对 26 个 Controller 的注解覆盖检查中，除公开登录端点 `/api/auth/login` 外，业务 API 控制器均有类级或方法级 `@RequirePermission`；`/health` 与 SPA 转发端点不属于 `/api/**` 拦截路径。此为静态注解检查，不代替角色权限组合的运行测试。
- 业务数据范围包含 `ALL`、`DEPARTMENT`、`SELF`。库存范围以仓库部门为边界；设备范围依赖 `asset_devices.department_id` 及使用人/保管人。`InventoryScopeService.java:16-32`、`AssetDeviceService.java:238-253`。
- 设备部门与仓库部门的权属语义，尤其“仓库内设备是否可以 `department_id=NULL` 且被部门范围用户访问”，尚需业务方确认和数据抽样；不可仅根据界面过滤判断越权或缺陷。

### 异常与事务

- 业务异常统一用 `BusinessException`，由 `GlobalExceptionHandler` 转成 `ApiResponse`；参数错误、数据约束冲突和未知异常分别映射 4xx/500。约束冲突会记录 warn，未处理异常记录 error；用户响应不返回堆栈。
- 入库/出库、领用、盘点、服务单等写操作使用 Spring `@Transactional`。库存/资产关键变化有锁、状态检查、条件更新及 ledger/history；这能降低并发冲突，但不能代替真实并发压力和故障恢复验证。
- 附件存储涉及数据库与 MinIO 双资源，不存在共同事务；当前使用事务回调进行对象删除/失败补偿，因此进程在外部操作窗口崩溃仍可能留下不一致。

### 操作追溯与应用日志

- 写类业务普遍通过 `OperationLogService` 写 `sys_operation_log`；库存流水和设备历史带操作者/`request_id`。`RequestIdFilter` 接受合规 `X-Request-Id` 或生成随机 ID，并放入响应及日志 MDC。
- prod 配置滚动日志文件，最大 10MB/文件、30 天历史、1GB 总量上限（`application-prod.properties`）。日志目录、磁盘告警、集中日志、访问审计保留与告警部署情况待验证。
- 报表导出路径没有调用 `OperationLogService`；附件下载路径也没有业务审计记录。登录失败只返回通用认证错误，未见失败计数/限速/锁定策略。详见风险项。

## 测试覆盖与未验证事项

### 已有证据

- 本地既有 `erp/target/surefire-reports` XML 汇总为 18 个 suite、181 个测试、0 failure、0 error、0 skipped；文件时间为 2026-10-19。该结果是既存构建产物，不是本轮重跑。
- `docs/phase10d-verification.md` 记录 2026-10-15 的 Maven 181 项测试与前端 build 成功，并称当时 `ERP_MYSQL_TEST=true`、`ERP_MINIO_TEST=true` 执行了实际 MySQL/MinIO 测试；也记录了当时 HTTP/JAR 探测。属于历史证据。
- 测试源码包含用户/API 测试及 Phase 2–10C MySQL 回归测试；MySQL/MinIO 测试按环境开关启用。`erp-vue/package.json` 仅声明 `dev`、`build`、`preview`，没有 lint 或浏览器 E2E 脚本。

### 本轮未验证

- 未运行测试/构建，避免访问配置数据库、产生构建产物或对环境造成影响；本报告不声称代码在当前工具链下编译通过。
- 未连接任何 MySQL/MinIO，未核查当前库的实际版本、迁移状态、表引擎、数据完整性、用户/角色配置或业务余额。
- 未做生产级并发、故障注入、网络中断、重复 HTTP 重放、附件回滚补偿、数据恢复、RPO/RTO 或备份保留验证。
- 未做浏览器 E2E、可访问性、真实扫码相机/打印机、文件恶意内容扫描、服务器部署或外部 TLS 检查。
- 未确认 DB/对象存储配置在当前运行进程中的实际注入状态、磁盘/日志轮转效果、监控告警、MinIO 持久卷、数据库账户权限和密钥轮换状态。

## 真实环境配置与外部依赖

| 项目 | 当前可见证据 | 真实环境待确认项 |
|---|---|---|
| Java | README/发布脚本要求 Java 17 | 实际生产 JVM 版本、进程管理和升级方式 |
| Node/npm | 前端构建要求 Node.js 22.18+、npm；仅构建/开发需要 | 发布机版本和依赖锁文件安装结果；运行 JAR 不需 Node |
| MySQL | MySQL 8 配置必需；根 `.env` 中 DB 配置键存在（未输出值）；Flyway V1–V18 | 当前连接目标、账号最小权限、TLS/网络 ACL、备份计划、库版本与实际 schema |
| MinIO | 私有 bucket 配置键存在；上传/下载依赖外部服务 | 当前 endpoint/bucket 归属、私有策略、持久介质、版本/加密、容量告警、可用性及备份 |
| 文件与日志 | 附件对象在 MinIO；应用 prod 日志落 `ERP_LOG_DIR` 或 `./logs` | 挂载与 ACL、空间/保留/告警、离机副本；日志是否集中管理 |
| 部署 | 单 JAR；脚本生成外部 `application.properties`，手工发布 | 审计日运行实例/JAR/配置版本、实际端口映射、TLS/域名、回滚演练；部署文档记载的 1Panel 状态为历史状态 |
| 秘密配置 | `.env` 存在且 DB/MinIO 配置键已设置；示例文件为占位值；seed 管理员键未配置 | 本报告不输出任何密码、密钥或令牌；无法确认进程是否加载、权限是否受限或是否已轮换 |
| 其他外部服务 | 未从当前实现识别出必需 SMTP/消息队列依赖 | 无证据表明其已部署；不把未发现的可选集成列为现网依赖 |

## 风险登记与适配优先级

优先级按真实环境影响评定：P0 表示可能造成重大数据损失/无法恢复或发布阻断；P1 表示核心业务控制、权限或可追溯性问题；P2 表示需要业务确认或运营成熟度改进。标为“待验证”的项目需先核实现状，不能仅凭静态检查断定线上故障。

### P0：恢复能力尚无可证明的运营闭环

- **影响**：数据库误删/损坏或 MinIO 故障时，可能无法恢复到可用且附件一致的时间点；业务中断及数据永久丢失风险。
- **位置/依据**：`docs/database-backup-restore.md:9,23` 记载 DB 备份脚本为人工执行、无自动调度/远程副本/告警且未做隔离恢复；`docs/minio-backup-restore.md:5,9` 记载无已确认对象备份目标、没有后台一致性修复或已验证对象恢复演练。历史记录曾手动生成一次 DB 备份，不等于持续保护。
- **判断**：源码/Runbook 明确未建立完整机制；审计日真实环境是否另有平台级备份属待验证。
- **建议**：由运维确认并落实 MySQL 与 MinIO 同时间点或可解释时间差的加密、受限、离机备份；定义频率、保留、RPO/RTO 和失败告警；在隔离环境演练 DB + bucket 恢复及元数据/对象 SHA-256 对账。
- **验收标准**：有可审计的最近成功备份和失败告警；按书面 RPO/RTO 在隔离环境恢复应用；抽样及全量一致性核查明确 READY 缺对象、孤儿对象和 DELETE_PENDING 的处置，恢复记录由业务/运维签认。

### P1：单阶段审批允许创建人审批自己的单据

- **影响**：削弱入库、出库、领用审批的职责分离，可能导致未经独立复核的库存/资产流转。
- **位置/依据**：`InventoryOrderService.java:112-120` 按权限审批但不比较创建人和当前用户；`RequisitionService.java:125-134` 的 `ensureStaff()` 只阻止 SELF 数据范围（`RequisitionService.java:321-323`）；`docs/requisition-management.md` 明确说明未新增禁止本人审批规则。权限分别授予意味着同时持有 create 与 approve 权限的用户可能走此路径。
- **建议**：先由业务负责人确认是否所有单据都要求 maker-checker；若要求，则 Service 层统一强制创建人不能审批本人，并评估管理员紧急例外的授权、理由与审计。
- **验收标准**：入库、出库、领用的创建人审批均被拒且不改变状态/库存；不同审批人路径仍成功；例外路径有独立权限、必填原因和操作日志；自动化回归覆盖。

### P1：附件双存储补偿失败后没有自动恢复路径

- **影响**：MySQL 元数据与 MinIO 对象可能分叉；上传回滚后留下孤儿对象，或删除长期停在 `DELETE_PENDING`、对象已删但元数据未更新。
- **位置/依据**：`AttachmentService.java:92-100` 上传回滚补偿失败只写 error；`AttachmentService.java:116-128` 删除先标待删除，提交后才删对象并另开事务标记删除，异常只写 warn。`docs/minio-backup-restore.md:9` 明确没有后台一致性修复服务。
- **建议**：把需要重试的对象操作状态持久化为 outbox/任务记录，实施限次退避重试、幂等处理和只读对账；对人工删除/恢复保留操作证据。不要因发现“孤儿”就自动批量删除。
- **验收标准**：对 DB 回滚、MinIO 暂不可用、删除成功但 DB 更新失败、进程中断分别注入故障；重试后元数据与对象达到一致且可观测，无重复删除造成业务错误。

### P1：登录失败防护未见于应用实现

- **影响**：公开可达登录入口可能遭受密码猜测；成功账号被接管后可执行其权限内的库存和资产操作。
- **位置/依据**：`AuthService.java:37-51` 仅查询账号、BCrypt 校验、创建 Token；未见失败计数、限速、锁定或告警。
- **判断**：应用代码未提供这些控制；反向代理/WAF 等外部防护是否存在待验证。
- **建议**：先确认入口暴露范围和外层控制；制定账号/IP 组合限速、异常失败告警和安全解锁规则，避免永久锁死造成拒绝服务；确保日志不记录密码或原始 Token。
- **验收标准**：超限请求按策略延迟或拒绝并触发告警；正常错误信息不泄露账号状态；管理员可审计解锁；登录、重置密码和 Token 生命周期回归测试通过。

### P1：报表导出及附件下载缺少业务审计记录

- **影响**：敏感资产/库存信息批量导出或附件读取后，难以还原操作者、筛选条件、业务对象和时间，削弱内部调查能力。
- **位置/依据**：`ReportService.java:39-44` 导出生成文件未写 `OperationLogService`；`AttachmentController.java:40-52` 下载调用 `AttachmentService.download()`，而 `AttachmentService.java:61-65` 没有审计调用。现有 `OperationLogService` 是显式业务日志，不等同于 HTTP 访问日志。
- **建议**：定义读取审计政策，优先覆盖导出、下载和高敏感查询；记录 actor、资源/类型、筛选摘要、request ID、结果/字节数，避免把文件内容、凭据或过度敏感筛选值写入日志。
- **验收标准**：授权下载/导出产生可按用户、时间、资源和 request ID 检索的审计事件；拒绝和失败路径按政策记录；审计失败行为和数据保留期限明确。

### P2：重复创建重试的业务幂等语义不清

- **影响**：客户端超时后重复提交，数据库唯一键能阻止第二张重复单，但客户端可能只收到冲突，无法确定第一次是否成功；人工重试或换 key 又可能形成重复单。
- **位置/依据**：V10/V11/V12 为主要单据定义唯一 `client_request_id`；`InventoryOrderService.create()`、`RequisitionService.create()`、`StocktakeService.create()` 写入请求键后直接插入，没有先按请求键返回既有单据的路径。唯一键是防重复底线，但不自动提供成功响应重放语义。
- **建议**：明确 API 幂等契约；对同一用户/请求键/相同 payload 返回原单，对同键不同 payload 返回冲突，并为请求键限定作用域和保留策略。若决定维持当前 409 语义，前端需提供按请求键恢复状态的办法。
- **验收标准**：模拟提交成功但响应丢失，再以相同键/载荷重试，仅产生一个单据且调用方能取回其 ID/状态；同键不同载荷可诊断拒绝；并发双提交结果确定。

### P2：主数据启用校验存在并发时间差

- **影响**：物资创建/更新检查分类、单位、品牌处于启用状态之后，其他事务可能立即停用引用；数据库外键只保护“存在”，不保护 active 状态，可能生成依赖被停用主数据的活动物资。
- **位置/依据**：`ProductService.java:7-13` 校验引用启用状态；`CategoryService.java:22-29`、`UnitService.java:6-9`、`BrandService.java:6-9` 可独立停用引用项；迁移有外键但没有 active 状态约束。
- **判断**：是否允许停用仍被引用的主数据属于业务政策；代码未显示跨表并发协调。
- **建议**：定义停用语义（是否只隐藏新建选项、是否允许历史引用），再按一致锁顺序在停用和创建/更新路径协调，或增加受控约束/显式冲突检查。
- **验收标准**：并发停用与新建/更新测试在任何提交次序下符合已确认政策；历史单据和报表仍能正确显示停用主数据。

### P2（待验证）：设备部门数据范围与仓库所有权可能不一致

- **影响**：仓库库存归属部门与设备 `department_id` 语义不同，部门用户可能看不到仓库内无部门设备，或错误假定其可访问；具体结果取决于现有数据和业务规则。
- **位置/依据**：`AssetDeviceMapper.java:54-62` 按设备部门筛选；`InventoryScopeService.java:16-32` 按仓库/设备部门控制范围；`AssetDeviceService.java:238-253` 拒绝无部门的部门级访问；`InventoryOrderService.java` 使用库存与设备关联处理单据。
- **建议**：先由仓储和资产负责人确认“在库设备部门归属”及跨部门操作政策，再用脱敏数据抽样核对 null/部门与仓库的组合；若需共享可见，明确授权模型和审计。
- **验收标准**：ALL/DEPARTMENT/SELF 对库存、设备列表、单据、附件和报表的一致性由权限矩阵测试证明；null department 情况有明确预期，不能误放行。

### P2：健康端点命名可能造成错误存活判断

- **影响**：若监控只轮询 `/health`，数据库或 MinIO 故障时仍得到 `UP`，可能把不可服务实例当成就绪实例。
- **位置/依据**：`HealthController.java:18-30` 中 `/health` 和 `/health/live` 恒返回 `UP`；仅 `/health/ready` 检查 DB 与 MinIO。
- **建议**：在部署探针和运维文档统一约定 liveness/readiness；监控告警使用 `/health/ready`，避免 readiness 检查失败时触发重启风暴。
- **验收标准**：演练单一依赖不可用时 readiness 返回 503 并标出依赖，liveness 仍能区分进程是否存活；负载均衡不把未 ready 实例接收业务请求。

### P2：前端缺少独立静态与浏览器流程门禁

- **影响**：构建成功不能发现权限路由、表单交互、下载、打印或移动视口中的业务回归。
- **位置/依据**：`erp-vue/package.json` 无 lint/E2E 脚本；`docs/phase10d-verification.md` 记载 lint 未配置且未做浏览器 E2E/打印机验证。
- **建议**：先确定上线所需的最小关键旅程，再用现有工具/依赖评估自动化；覆盖登录与权限、单据状态转换、附件下载、导出及深层链接。新增依赖按仓库规范说明理由和维护成本。
- **验收标准**：CI 对约定的关键旅程在桌面与窄屏运行；权限拒绝、接口失败、空状态和重复提交都有断言；不把纯 build 通过作为业务验收结论。

## 下一阶段推荐顺序与依赖

1. **确认目标环境和恢复基线（P0）**：运维确认当前部署、MySQL/MinIO 目标、账户权限与备份现状；确定 RPO/RTO、备份/保留/告警设计并在隔离环境演练。恢复能力是后续真实数据导入和业务上线的前置条件。
2. **确认业务控制政策（P1/P2）**：由库存、资产、部门负责人签认审批人分离、审批例外、设备部门归属、主数据停用语义和报表口径；这些决策决定后续权限与数据模型验收。
3. **修复核心安全和追溯缺口（P1）**：按已确认政策实现 maker-checker；补齐登录失败控制；建立导出/附件下载审计。形成最小权限/异常路径回归用例。
4. **建立附件恢复闭环（P1）**：依赖第 1 步确定的 MinIO 备份/恢复目标，再实现可重试操作状态与对账/告警，并运行跨服务故障注入。
5. **收敛数据一致性与幂等契约（P2）**：落实主数据 active 并发策略、单据重复请求恢复语义及设备范围矩阵；通过 MySQL 并发测试验证约束与锁顺序。
6. **建立发布验收门禁（P2）**：在功能政策稳定后增加必要的 lint/浏览器关键旅程、桌面/窄屏检查、部署 readiness 和回滚演练；再基于脱敏或专用测试数据做端到端验收。

建议优先处理的前三项：**(1) P0 数据库与 MinIO 备份/隔离恢复演练；(2) P1 审批人分离；(3) P1 附件跨 MySQL/MinIO 的可重试恢复与对账**。登录限速和读取审计也属于上线前应完成的 P1 控制。
