# 教具位置快照导入前最终核查（2026-10-23）

## 范围与结论

仅执行现有环境只读检查、原始 Excel 核对、本地静态代码检查和新逻辑备份。未执行 V19–V21 迁移、产品创建、Excel 导入或线上部署。现有环境按承载真实业务的数据环境保护。用户确认台账截止日期为 2026-10-23，仅覆盖表内设备，状态为“借出”；该状态不构成借用单或库存交易历史。

## 运行中 ERP 与数据库目标

- 通过既有 SSH 管理通道读取筛选后的 Docker 元数据：运行容器 `erp` 使用 `1panel/java:17`，宿主机 8090 映射容器 8080；`/home/hongyi/erp` 挂载到 `/app`。未输出容器完整 inspect 或环境变量值。
- 运行 Java 进程实际载入的 `/app/config/application.properties` 与宿主机 `/home/hongyi/erp/config/application.properties` 为同一 inode；启动参数含 `file:/app/config/application.properties` 和 `prod`。配置中数据源目标为 `192.168.1.247:3307/erp`。进程环境未见数据源、配置或 profile 覆盖键，命令行也未见数据源覆盖。通过进程网络命名空间观察到该 Java 进程至 `192.168.1.247:3307` 的多个已建立 TCP 连接。对该地址的只读 MySQL 会话返回 `DATABASE()=erp`、MySQL 8.0.46。配置、进程和连接证据相符。
- 部署文件 `/home/hongyi/erp/erp.jar` SHA-256 为 `9A419EAA7D8622C304B8DAE54A54DF0A41C9E6619D94E90606DF71DF3B6AF289`；manifest 版本 `0.0.1-SNAPSHOT`、Spring Boot `4.1.1`。JAR 内最高迁移 V18，未包含位置预检或导入类。JAR 没有 `git.properties` 或 build-info；不能从该 artifact 证明具体 Git 提交。当前仓库的新代码并未部署。

## 产品主数据核对

代码证据：`md_products.product_name` 是必填正式名称，`md_brands.brand_name` 保存品牌，`md_products.model` 保存型号。`ProductRequest.productCode` 必填且不超过 64 字符，`md_products.product_code` 全局唯一；`md_products.id` 是数据库自增主键。`ProductService.create` 只使用请求提供的业务编码，不自动生成。分类、品牌、单位 ID 必须指向启用主档，产品类型须为 `DEVICE` 才能关联单件设备。

实时只读查询：产品 2 条、品牌/分类/单位各 1 条；无“可旺”品牌或“机器狗”相关产品候选。现有分类和单位均启用，但名称符合占位式 `P5_...` 模式，没有证据证明其业务含义适用于教具。此前拟定的品牌编码 `BRAND-KW` 和产品编码 `JG-KW-JQG-001` 当前冲突数均为 0；它们只是尚未创建的候选业务编码，建档时须重新核对唯一性。不能凭“可旺”这个来源品牌推断正式产品名称。

最小待确认项：正式产品名称；适用的分类与计量单位（可确认现有项的真实含义，或由业务方确定新项）；品牌及产品候选业务编码；产品是否启用 SN/MAC 跟踪和固定资产属性。已确认的品牌是“可旺”、型号是“机器狗”。产品 DTO 允许把“可旺”填入 `model`，但当前位置快照对账要求型号为“机器狗”；若要改用“可旺”作为型号，需要先更改业务约定和对应校验，不会自动把它同时写成正式名称。

## 编号人工核查

原 Excel 不变。重新解析得到 195 条有效记录、38 行空白、17 种位置，原始编号 195 个不同值。需人工核实的 15 行为第 18、27、29、34、35、37、56、58、59、61、64、66、73、96、102 行。含每行**原始单元格值、实际类型、底层数值存储、风险和具体确认问题**的清单位于 Git 忽略的 `.local/ERP_DEVICE_CODE_REVIEW.md`，未复制完整台账。第 18 行内部空格使编号不符合 ERP 格式；第 58 行末尾有一个 U+0020 空格；13 个数值型单元格当前存储四位整数，不能排除进入 Excel 前已失去前导零。不得直接去空格、补零或把候选字符串视为设备身份。

## 新数据库备份

确认应用目标后，使用本地 MySQL Community `mysqldump 8.0.46` 和现有 `scripts/backup-mysql.ps1`，以 `--single-transaction --quick --routines --triggers --events --hex-blob --default-character-set=utf8mb4 --set-gtid-purged=OFF --column-statistics=0 --databases erp` 生成新备份，命令退出码 0。备份时间 2026-10-23 14:40:34（Asia/Shanghai），路径：

`%LOCALAPPDATA%\ERP-Real-Adaptation-Backups\preimport-20261023-144034-fa08d461\erp-20261023-144034.sql`

文件 113,404 bytes；SHA-256 `E1D81A28362B46A9C8D96C05552588B76E1232D4CB1509A863A79B8994CF31B0`。目录 ACL 已禁用继承，仅当前 Windows 用户及 SYSTEM 可访问；文件继承此目录权限，路径位于仓库和 Web 根目录之外，未覆盖旧备份，也未加入 Git。备份前只读检查：42 张基表全部 InnoDB，触发器、存储过程/函数、事件各 0。备份静态检查：42 条建表定义、15 张表的插入数据、Flyway 与产品数据、dump 完成标记均存在。dump 还含 `CREATE DATABASE`、`USE erp` 和 42 条 `DROP TABLE IF EXISTS`；**绝不可在现有库直接执行该文件**。本轮没有恢复演练，也没有 MinIO 同步备份；本备份仅是数据库逻辑备份，尚未证明完整 ERP 可恢复。

## 迁移与写入路径静态复核

- 线上 Flyway 最高 V18、失败 0；V19 审计表和 V20 位置字段不存在。V19 的 `sys_user`、`asset_devices`、`wh_warehouses`、`inv_opening_balances` 引用表均已存在；V20 的 `asset_devices.location_id` 与 `asset_device_history.to_warehouse_id` 锚点列存在；V21 依赖 V19，扩充审计原文及请求键，并将 V19 的 `mode` 长度从 16 改为 32，以容纳 `LOCATION_SNAPSHOT`。版本顺序须由 Flyway 执行，迁移脚本本身不支持人工重放；尚未在真实库执行或验证 DDL 时间及锁影响。
- V20 的设备、历史字段已贯穿 Entity、DTO、Mapper、Service、Controller 与设备页；旧编辑请求不提供新字段时，Service 保留原值。来源原文保存在审计行，设备当前姓名/位置后续修改会在历史中记录前后值。
- `system.device.create` 保护预检、数据库核对和导入接口；核对/导入 Service 还要求 `ALL` 数据范围。审计批次保存操作者、源文件哈希、截止日期、范围和请求 UUID，审计行保存源行号、原始编号、单元格类型及处理结果。请求键、批次行和设备编号均有数据库唯一约束；Service 在事务中重新核对并处理并发冲突。`@Transactional` 包围批次、设备、历史和操作日志，异常应使这些写入回滚；真实 MySQL 回滚尚未实测。
- 新增设备只写 `asset_devices`、基础历史、操作日志和导入审计，状态为 `BORROWED`。代码未调用借用单、库存余额、库存流水或学校仓库写入路径；当前库触发器数为 0。写后使用 `AssetDeviceMapper.selectById` 从数据库重新读取**本次新增设备**并核对编号、产品、状态、姓名和位置；这仍发生在提交前的同一事务中，不等于提交后独立对账，也没有对库存总量做自动前后校验。
- 成功批次会记录无效和疑似行；若整个事务发生致命异常，批次和逐行审计也随事务回滚，数据库内不会保留该失败尝试的行级审计。客户端能重试，失败请求须依赖应用错误/请求日志追踪。这是后续集成测试与正式操作记录的已知限制。

## 当前阻断与后续动作

产品正式名称、分类、单位及其产品档案尚未确认/创建；15 个编号身份问题尚无人工确认。静态核对仍为可新增 0、已一致 0、冲突 0、无效 1、疑似 14、主数据缺失 180。当前设备、库存余额和库存流水只读计数均为 0；本轮无业务写入，故无导入后计数。实际新增、跳过、冲突、失败均为 0（**未发起导入**）。

下一阶段先关闭产品与编号确认项，再复核备份时效、迁移 DDL、部署 artifact/回滚方法；在可控窗口执行 V19–V21 与部署，使用真实接口重新预览，复核可导入集合后才允许正式增量导入。部署、迁移、导入和恢复测试本轮均未执行。
