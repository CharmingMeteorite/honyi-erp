# ERP 隔离测试环境准备与服务器部署核实

核查日期：2026-10-21。服务器证据采集时间包含 `2026-10-21T08:29:19Z`，均为当次快照。

本轮结论：已通过用户提供并授权的 SSH 通道核实 `192.168.1.247` 的 Docker 结构。现有 ERP、MySQL、MinIO 均按**可能承载真实业务的数据环境**保护。它们分属不同 Compose 项目，却共享主机、磁盘和 `1panel-network`，不是已隔离测试环境。可以设计同机新增测试实例；尚未创建测试资源、验证出口阻断或演练恢复，隔离与恢复门槛均未关闭。

本报告补充 [基线审计](ERP_REAL_ADAPTATION_BASELINE.md)、[数据映射](ERP_REAL_DATA_MAPPING.md)、[环境就绪度](ERP_ADAPTATION_ENVIRONMENT_READINESS.md) 中此前缺少的服务器证据。历史报告中的“未远程验证”保留为当时事实；本次证据不等同于数据库、对象内容或业务功能验证。

## 1. 执行边界与工作区基线

- 先读取 `AGENTS.md`、`docs/coding-conventions.md`、`docs/reference-code.md`、README、上述三份报告、部署及备份文档、Compose、应用配置与相关脚本。
- 分支：`feature/ui-premium-redesign`，跟踪同名 origin 分支；HEAD 为 `45a1e2f`。已查看最近 5 次提交。
- 开始时已有 5 个跟踪文件改动：`README.md`、`docs/deployment-guide.md`、`erp-vue/src/views/LoginView.vue`、`AssetDeviceController.java`、`Phase2MySqlRegressionTests.java`；统计为 17 行增加、3 行删除。
- 开始时已有 9 个未跟踪文件：三份已有审计报告、`DeviceLocationPreviewService.java`、`DeviceLocationPreviewView.java`、`DeviceLocationPreviewServiceTest.java`、两个 `scripts/build-and-run` 脚本、根目录原始 Excel。均保留，未暂存或提交。
- 本轮唯一新增文件为本报告；对开始时的 14 个已有改动/未跟踪文件建立 SHA-256 基线，结束比较全部一致，未覆盖既有工作。
- SSH 使用已有 known_hosts 中的目标主机记录，开启 `StrictHostKeyChecking=yes`，通过交互式密码认证；没有修改 SSH 配置、接受新主机密钥或读取私钥内容。初次检查用户 SSH 目录遇到权限拒绝，后续只读检查成功；不能据此前失败判断目录不存在。
- 账号能 SSH 登录，但不在 Docker 组；直接 Docker 请求返回权限拒绝。`sudo -n` 需要密码，随后以交互认证的 sudo 执行限定只读命令成功。这仅证明当次检查权限，不表示已批准部署、恢复或其他管理操作。
- 未连接 MySQL/MinIO、访问 ERP HTTP 或 readiness、执行 SQL、导入 Excel、恢复备份、运行迁移或集成测试。未创建/启动/停止容器或卷，未改变部署、系统配置和服务。SSH/sudo 本身可能生成服务器正常登录审计记录。
- 输出仅含选定的容器结构、资源和配置摘要；没有打印密码、令牌、容器环境变量、完整 inspect、完整启动命令或业务数据。

## 2. 已核实的服务器 Docker 结构

### 2.1 容器与地址

证据：远程 `docker version`、`docker compose version`、`docker ps -a --format`、经筛选的 `docker inspect --format`。

| 容器 | 镜像 | 当次状态 | 宿主机映射 | 所在网络 |
|---|---|---|---|---|
| `erp` | `1panel/java:17` | Running，约 2 天 | 8090 → 8080，TCP/UDP，IPv4/IPv6 所有接口 | `1panel-network`，172.18.0.7 |
| `1Panel-mysql-lpKp` | `mysql:8.0.46` | Running，约 7 天 | 3307 → 3306/TCP，IPv4/IPv6 所有接口；33060 未发布 | 同网，172.18.0.6 |
| `1Panel-minio-F2iP` | `minio/minio:RELEASE.2025-09-07T16-13-09Z` | Running，约 8 周 | 9000、9001 → 同号 TCP，IPv4/IPv6 所有接口 | 同网，172.18.0.2 |
| `ems` | `1panel/java:17` | Running，约 8 天 | 8080 → 8080，TCP/UDP，IPv4/IPv6 所有接口 | 同网，172.18.0.3 |
| `1Panel-mysql-FBox` | `mysql:8.0.46` | Running，约 8 周 | 3306 → 3306/TCP，IPv4/IPv6 所有接口；33060 未发布 | 同网，172.18.0.4 |
| `kkfileview` | `kkfileview:5.0.0` | Running，约 5 天 | 8012 → 8012，TCP/UDP，IPv4/IPv6 所有接口 | 实际接入同网，172.18.0.5 |
| `1Panel-openresty-twDH` | `1panel/openresty:1.31.1.1-2-3-noble` | Running，约 8 周 | host 网络，无 Docker 端口映射 | `host` |
| `homebox` | `xgheaven/homebox:latest` | Exited (0)，约 8 周 | 无发布端口 | 配置关联 `1panel-network`，不在活动端点列表 |

Docker Server `29.7.2`，Compose `v5.4.0`，8 个容器中 7 个运行。状态来自 Docker 元数据，未验证应用就绪、数据库可读或对象可用。容器 IP 会随重建变化，不作为测试配置的固定目标。OpenResty 的站点、代理关系及 8088 监听归属未检查，不能将其他项目的服务自动归于 ERP。

MinIO 启动参数的定向布尔检查确认 `server`、`/data`、API `:9000` 和 console `:9001`；未打印完整参数。只证明启动配置，不证明 bucket 存在或 API 业务健康。

### 2.2 Compose 项目及部署位置

| 服务 | Compose 项目 / service | Compose 文件与工作目录 |
|---|---|---|
| ERP | `erp` / `java` | `/opt/1panel/runtime/java/erp/docker-compose.yml`；工作目录为同级目录 |
| ERP 对应 3307 MySQL | `mysql-erp` / `mysql-erp` | `/opt/1panel/apps/mysql/mysql-erp/docker-compose.yml`；工作目录为同级目录 |
| MinIO | `minio` / `minio` | `/opt/1panel/apps/minio/minio/docker-compose.yml`；工作目录为同级目录 |
| 另一 MySQL | `mysql` / `mysql` | `/opt/1panel/apps/mysql/mysql/docker-compose.yml` |
| EMS | `ems` / `java` | `/opt/1panel/runtime/java/ems/docker-compose.yml` |
| OpenResty | `openresty` / `openresty` | `/opt/1panel/apps/openresty/openresty/docker-compose.yml` |

来源为 `com.docker.compose.project/service/project.config_files/project.working_dir` 四个指定 label。ERP、3307 MySQL、MinIO 的配置文件存在也已通过文件元数据检查确认。它们是不同 Compose 项目；仓库 `docker/docker-compose.yml` 不是这三个运行项目的完整部署定义。`kkfileview` 和 `homebox` 未见这些 Compose label，其创建方式待管理员确认。

### 2.3 持久化挂载与共享范围

| 容器 / 用途 | 宿主机源路径 | 容器目标 | 类型与写权限 |
|---|---|---|---|
| ERP 应用、配置和可能的日志 | `/home/hongyi/erp` | `/app` | bind，读写 |
| ERP 启动脚本 | `/opt/1panel/runtime/java/erp/run.sh` | `/run.sh` | bind，读写 |
| ERP 启动变量文件 | `/opt/1panel/runtime/java/erp/.env` | `/.env` | bind，读写；内容不输出 |
| 3307 MySQL 数据 | `/opt/1panel/apps/mysql/mysql-erp/data` | `/var/lib/mysql` | bind，读写 |
| 3307 MySQL 配置、日志 | 同级 `conf/my.cnf`、`log` | `/etc/my.cnf`、`/var/log/mysql` | bind，读写；另有只读时区挂载 |
| 3306 MySQL 数据 | `/opt/1panel/apps/mysql/mysql/data` | `/var/lib/mysql` | bind，读写 |
| MinIO 对象 | `/opt/1panel/apps/minio/minio/data` | `/data` | bind，读写 |
| MinIO 证书 | `/opt/1panel/apps/minio/minio/certs` | `/root/.minio/certs` | bind，读写 |

`docker volume ls` 当次没有命名卷。**没有命名卷不等于没有持久化数据**，这里使用 bind 目录。两套 MySQL 数据目录及 MinIO 数据目录的 realpath 各不相同、inode 不同，未见它们挂载同一数据路径；均位于同一文件系统设备，不能作为独立故障域或离机备份。未读取这些数据目录内的数据库文件或对象。

EMS 使用 `/home/hongyi/ems`；OpenResty 使用 `/opt/1panel/apps/openresty/...`、`/opt/1panel/www/...` 等目录，且采用 host 网络。所检查容器的挂载中没有发现 ERP/MySQL/MinIO 核心数据路径被其他容器重复挂载；这只是当次 Docker 清单范围内的结果，未审计宿主进程、其他挂载命名空间、备份任务或目录 ACL 的全部访问者。

`1panel-network` 为 bridge，`internal=false`，子网 `172.18.0.0/16`，活动端点含 ERP、EMS、两套 MySQL、MinIO 和 kkfileview。另有默认 bridge `172.17.0.0/16`、host、none。没有发现专用 ERP 测试网络或测试容器。现有服务存在明确的主机/网络共享；bucket 跨项目使用情况与凭据权限范围没有核实。

### 2.4 应用配置关系及尚不能确认的事项

定向读取宿主机应用配置，只输出必要的地址和是否配置，敏感值不输出：

| 配置来源 | 核实结果 | 证据限制 |
|---|---|---|
| `/home/hongyi/erp/config/application.properties` | 数据源主机 `192.168.1.247`，端口 3307，schema `erp`；账号及密码已配置 | 没有连接验证，也未读取账号权限 |
| 同一文件 | MinIO endpoint 为 `192.168.1.247:9000`；配置 bucket 为 `erp`；访问密钥与秘密密钥已配置 | bucket 存在、策略、对象及其他项目是否共用均未验证 |
| 同一文件 | `spring.flyway.enabled=true`；该文件未设置管理员 seed 账号/密码 | 不能排除其他配置源覆盖；启动应用存在迁移风险 |
| 服务器启动 `.env` 的 `EXEC_SCRIPT` | 已配置，引用 `/app/config/application.properties`，包含 `prod` 参数 | 仅输出布尔结果；没有读取运行进程环境或声称 profile 代表生产性质 |
| 服务器 `run.sh` | 引用 `/.env` 和 `EXEC_SCRIPT` | 与应用目录挂载共同支持启动链判断，不证明运行进程已经加载当前文件版本 |
| 外部配置权限 | `config/` 为 0700，配置文件为 0600，属部署用户 | 这是文件元数据，未完整审计 ACL、备份访问与秘密轮换 |
| 本地根 `.env` | DB 与 MinIO 的必要键非空，地址同为上述现有环境 | 是**现有环境配置**，不得作为测试配置 |

因此，HTTP 8090→`erp`、TCP 3307→`1Panel-mysql-lpKp`、TCP 9000/9001→`1Panel-minio-F2iP` 的端口关系已核实；应用配置指向这些服务也有文件证据。实际连接、数据库内容、bucket 存在性和业务归属仍未验证。文档称“开发库”、运行参数含 `prod`、数据库名叫 `erp`，都不能据此判定是否承载正式业务。

## 3. 资源与隔离判定

远程只读检查：Linux `6.8.0-138-generic x86_64`；Docker systemd 服务 active/running；8 CPU，约 15.6 GiB 物理内存。`free -h` 当次约 12 GiB available，4 GiB swap。`df -h -T / /var/lib/docker /opt /home` 均显示根 ext4：约 250 GiB 总量、26 GiB 已用、212 GiB 可用。Docker root 为 `/var/lib/docker`。单次 `docker stats --no-stream` 显示现有容器有负载，但不能证明业务峰值容量、IOPS 或后续资源保障。

`ss -ltn` 当次监听包括 22、53、80、443、3306、3307、8012、8080、8088、8090、9000、9001。候选 18090、13307、19000、19001 当次未出现在监听/已列 Docker 发布端口中；这不是端口预留，部署前必须重查 TCP、UDP、Docker 映射与维护计划。

本地 Windows 的 PATH 检查找到 SSH、WSL、Java/javac，未找到 Docker/Compose/Podman/MySQL/MinIO/mc/Maven 命令；不能推断这些软件在任何位置都未安装。此前本地能力检查记录了 MySQL80 服务、本机 MySQL 二进制及 Maven 缓存，而 WSL 状态检查曾被拒绝。均未启动或复用。本轮服务器 Docker 已可读访问，因此不需要为设计方案自动安装本机工具。

| 隔离项目 | 当前证据 | 判定 / 还缺什么 |
|---|---|---|
| 测试 MySQL 实例与数据卷 | 当前清单只有两套既有 MySQL；用途未完整确认 | 隔离未证实；需全新测试实例、卷及唯一资源清单 |
| 测试 MinIO、bucket、对象卷 | 当前只发现既有 MinIO；`erp` 是应用配置值 | 隔离未证实；需全新实例、测试 bucket 和卷 |
| 测试网络及禁止回连 | 既有共享网络 `internal=false` | 隔离未证实；需专用网络及经过验证的访问阻断 |
| 测试配置/凭据 | 现有配置仍指向现有服务 | 尚未准备；不能通过切换 profile 解决 |
| 资源与管理权限 | SSH/sudo 只读检查成功，磁盘/内存有余量 | 有方案基础；峰值预算、部署权限和维护批准待确认 |
| 备份恢复 | 有 SQL 静态证据，没有配套对象证据及演练 | 未就绪 |

只有实例、数据路径、网络、bucket、凭据和应用实际目标均有证据，才能标记“已隔离”。数据库名不同、Compose 项目不同、文件不同或 profile 不同均不足以关闭门槛。

## 4. 本地 SQL 备份静态核查

只读取 `.local/backups` 内现有文件，未修改原件、执行文件或连接数据源。下表 mtime 为文件系统 UTC 时间；dump 完成注释无时区，不能直接当作一致性快照时间。

| 文件 | 字节数 | mtime（UTC） | dump 完成注释 | 建表 / 删表 | CREATE DATABASE / USE |
|---|---:|---|---|---|---|
| `erp-pre-phase8-20261014-105710.sql` | 75068 | 2026-10-14 02:57:11Z | 2026-10-14 10:57:11 | 34 / 34 | 未检出 |
| `erp-pre-phase9-20261014-153044.sql` | 102397 | 2026-10-14 07:30:46Z | 2026-10-14 15:30:46 | 39 / 39 | 未检出 |
| `erp_pre_phase10c_20261015_103812.sql` | 105011 | 2026-10-15 02:38:13Z | 2026-10-15 10:38:13 | 40 / 40 | 未检出 |
| `erp-20261015-115750.sql` | 110040 | 2026-10-15 03:57:51Z | 2026-10-15 11:57:51 | 42 / 42 | 含 `CREATE DATABASE erp` 与 `USE erp` |

SHA-256（本次计算，不能替代来源方签认或历史可信校验单）：

```text
610cc9860a260da25b71cf849b7cd4dd988cd1edf04495b18ea3343c6713d2a9  erp-pre-phase8-20261014-105710.sql
55847bc7a4a7171ef28a3f59072467e5e85fc1804ef1cf45425e9997bf5cdae4  erp-pre-phase9-20261014-153044.sql
aa426fa95829d71d3cf41326ee2194c459dd966374c5f25a35544e895680f918  erp_pre_phase10c_20261015_103812.sql
d079fbbc17d7fb945b0b136d466168970485dca0c6735aaa63b72b8842e774f1  erp-20261015-115750.sql
```

核查结果与限制：

1. 四份都有 `flyway_schema_history`、dump 完成注释、`LOCK TABLES`、MySQL 版本可执行注释。文件头的服务端及导出工具版本为 8.0.46，建表引擎均为 InnoDB；排序规则含 `utf8mb4_unicode_ci`，较新文件也有 `ascii_bin`。这些是导出文件内容，不证明现在线上版本、数据或导出期间没有 DDL。
2. 四份均只有四条顶层 `INSERT INTO`，目标为 `flyway_schema_history`、`sys_permission`、`sys_role`、`sys_role_permission`；未发现设备、产品、用户、库存或附件表的 INSERT。最新文件有 `sys_attachments`/`sys_notifications` 的结构，未见其数据插入。不能把这些备份当作包含当前实际设备的业务快照，也不能用它们对账得到“现 ERP 缺少 195 件”的结论。
3. 检查可执行注释、屏蔽字符串后，未检出用户创建、GRANT/REVOKE、触发器、过程、函数、事件、DEFINER、DROP DATABASE、TRUNCATE、DELETE/UPDATE、SET GLOBAL、LOAD DATA/SOURCE/OUTFILE、GTID_PURGED 或外部 tablespace 路径。普通全文词搜索会命中种子内容中的权限词，不能据此认定存在授权语句。此处是有限静态扫描，**不是完整 SQL 语法/执行安全证明**。
4. 明确存在的 `DROP TABLE` 足以破坏已有目标；最新文件的 `USE erp` 会覆盖客户端默认 schema。其余三份没有 USE 也并不安全，因为仍会向当前所选库删建表。仅更换恢复参数里的库名不能保证隔离。
5. 恢复依赖兼容 MySQL 8、字符集/排序规则、外键/CHECK 支持、session 设置及受控导入权限；不包含可直接复用的账号授权。恢复账号、应用账号、只读对账账号需在测试侧分别准备。
6. 文件完整标记及哈希只能证明当前文件结构和可复算性，不能证明来源可信、事务时间点、数据齐全、跨 MinIO 一致或可以成功恢复。四份原件保持不变，不改写库名或赋予“已演练”状态。

### MinIO 与配套备份证据

- 本地 `.local/backups` 只有上述四份 SQL，没有对象备份或清单。
- 服务器 `/opt/1panel/backup` 存在；只读遍历至相对目录深度 4，当次看到 0 个文件且无遍历错误。不能由此断言服务器其他路径、离机目标或 1Panel 远端存储不存在备份；它们未获证据。
- 没有与 SQL 完成时间匹配的 bucket 快照、对象清单、版本/删除标记、摘要、加密依赖、备份任务成功记录及恢复记录。不要将运行中的 `/data` 目录当备份，更不能直接复制在线数据库数据目录作为逻辑恢复替代。
- 既有 [MySQL Runbook](database-backup-restore.md) 和 [MinIO Runbook](minio-backup-restore.md) 是操作说明；不代表已经执行或恢复成功。`scripts/backup-mysql.ps1` 固定现有服务目标，本轮没有执行。

## 5. 推荐的最小隔离部署设计（尚未创建或运行）

### 5.1 方案比较与选择

| 方案 | 当前基础 | 成本与限制 | 建议 |
|---|---|---|---|
| 本机 Windows 独立服务/容器 | 本机 Docker 命令未找到，已有本地 MySQL 服务不应混用 | 需另行安装/准备，需重新证明路径和网络隔离 | 不作为当前首选；不自动安装 |
| 192.168.1.247 新增专用测试容器 | Docker/Compose 可用，资源当次有余量，已有管理通道 | 与既有服务共享宿主机/磁盘/管理员；必须限制资源和回连 | **有条件推荐**，先审批和完成下列证据门槛 |
| 独立测试 VM/服务器 | 未提供可用实例、配额或管理资料 | 准备成本较高，网络仍需隔离 | 若无法在同机证明出口/宿主机访问阻断，改用此方案 |

推荐方案是全新 Compose 项目，不向现有三个 Compose 文件添加服务，不复用既有容器。以下是部署规格，**不是已生效配置**；本轮只新增报告，没有生成或修改任何部署文件。

### 5.2 具体规格

以 `erp-iso-20261021` 为候选唯一项目名，正式执行前重查重名。预定目录 `/srv/erp-iso-20261021`，必须确认不存在既有业务、符号链接或共享挂载后才可另行授权创建。

| 项目 | 设计 | 验收证据 |
|---|---|---|
| MySQL | 新服务 `mysql-test`，以 `mysql:8.0.46` 为兼容性候选并锁定实际 digest；全新数据卷 `erp-iso-20261021_mysql_data` | 新容器 ID、镜像 digest、唯一 Mountpoint/realpath，无指向两套现有 MySQL 目录的 driver option/bind |
| schema | 独立实例内可保留 `erp`，便于原样恢复含 USE 的 dump | 实例独立先于库名判断；不能连接现有 3307/3306 |
| MinIO | 新服务 `minio-test`，候选使用当前同版并锁定 digest；全新卷 `erp-iso-20261021_minio_data` | 新实例/卷，无复用现有 `/opt/1panel/apps/minio/minio/data`，不导入现有管理凭据 |
| bucket | 候选 `erp-iso-20261021`，只在全新 MinIO 内创建，私有策略 | 目标 endpoint、bucket、权限清单由管理员签认；不将现有 `erp` 作为测试服务目标 |
| 网络 | 新 bridge `erp-iso-20261021_backend`，`internal: true`，子网先做冲突检查；仅三项测试服务接入 | 没有 `external` 现有网络、host 模式、额外网卡、host-gateway/生产地址别名或 Docker socket |
| 应用 | 新容器，独立 JAR、配置和日志挂载；JAR 记录 SHA-256/代码版本，不挂载 `/home/hongyi/erp` | 只认测试 DNS `mysql-test:3306`、`minio-test:9000`，DB schema `erp`，bucket 为测试值 |
| 凭据 | 测试专用 MySQL root/恢复/应用/只读账号，MinIO 管理与应用账号分别新建 | 秘密由管理员生成并受限保存，测试账号不具有既有服务权限；文件/目录按 0600/0700 管理 |
| 端口 | 默认仅应用 `127.0.0.1:18090 → 8080/TCP`；MySQL、MinIO 和 console 不发布宿主端口 | 重新核查监听与 inspect；访问使用单独获准的 SSH 隧道，外网接口无测试服务发布 |
| 可选诊断端口 | 必要时才另行批准 loopback 13307、19000、19001 | 本轮仅检查过当次未占用，不预留、开放或自动使用 |
| 资源 | 先申请约 4 GiB 内存、3 CPU 的总测试预算，再按组件分配；日志轮转与磁盘限额需落实 | 资源负责人签认、峰值余量和 IO 预算；当前余量不是容量承诺 |
| 挂载和权限 | 新命名卷优先；配置、JAR、备份输入只读挂载，恢复与运行容器分开 | 不使用 `volumes_from`、已有卷、现有数据目录或具高权限的容器；volume driver options 不得回指生产目录 |

同机下独立目录/卷仍共享物理磁盘，不能作为灾难恢复隔离。若测试压力、保密或主机管理员边界无法接受，使用独立 VM/主机。

### 5.3 防止意外回连的必要措施

1. 测试进程不得加载根 `.env`、`.local/releases/config`、服务器现有配置或开发 shell 遗留环境。使用全新独立的测试配置目录和明确配置入口；完整列出 Spring 配置文件、环境及命令行的覆盖优先级，检查 import/additional-location，禁止可选配置回退到既有文件。
2. 连接目标必须显式为测试 DNS；入口在首次网络请求之前验证 DB host/port/schema、MinIO host/port/bucket 的允许列表，缺配置或目标不符立即失败。**当前应用没有经过本轮实现和验证的测试目标保护器**；本项需要在下一阶段落实，不能仅凭文档当作已生效。
3. MySQL 不发布端口，MinIO 不发布端口；测试应用不加入 `1panel-network`，不挂载 Docker socket。`internal: true` 只能提供部分网络限制，不能单独证明不能通过宿主机、桥接网关或已发布端口访问现有服务。
4. 由管理员确认 Docker 29 的实际防火墙后端及主机规则，在获准窗口为测试网段落实默认拒绝、仅允许测试服务通信的策略。阻断必须涵盖宿主地址/网关、现有 192.168.1.247 服务、172.18.0.0/16、其他生产路由及 IPv6；规则位置和命令须按实际 nftables/iptables 路径审核，不在本轮修改。
5. 当前禁止探测 MySQL/MinIO，因此本轮未做回连测试。以后仅在另外授权下，用管理员控制的无敏感数据哨兵、路由/规则计数器和被阻断日志验证；任何针对现有服务的负向探测需单独获准。测试 DNS 解析、容器 inspect、允许列表失败用例及出口证据应共同留档。
6. 测试应用首次启动必须显式 `FLYWAY_ENABLED=false`，管理员 seed 变量为空，并核查实际配置。独立阶段需要迁移或造合成数据时再单独批准；部分测试类会强制打开 Flyway，不能认为一个环境开关可覆盖它们。

已有 `scripts/build-release.ps1:39-57` 会读取本地 `.env`、强制现有 DB 地址并启用真实 MySQL/MinIO 测试；`scripts/build-and-run.ps1` 会使用生成的现有配置。二者不能充当隔离部署入口，本轮均未执行。`Phase2MySqlRegressionTests.java:28-36` 没有 MySQL 环境门禁且启用 Flyway/写操作，事务回滚不等于安全隔离；禁止直接运行全套 Maven 测试验证环境准备。

## 6. 管理员准备步骤与恢复演练门槛

下列为将来执行顺序；本轮只完成了结构、配置摘要、资源及备份静态检查。创建资源、账号、bucket、网络规则、恢复或启动均需后续明确授权。

1. **环境定性与批准**：业务/运维确认现有服务归属、维护约束、RPO/RTO、测试负责人、资源预算、允许操作和秘密交付方式。不把 SSH 登录授权扩展成恢复或部署授权。
2. **材料交付**：提供可信 MySQL 备份及来源、版本、导出选项、起止时间/时区、SHA-256；提供匹配 ERP bucket 的对象备份或受控对象清单、版本、时间点、大小/摘要、失败项。清单只能证明对象范围，不能替代用于恢复的文件正文。
3. **一致性声明**：管理员提供数据库与文件的共同写入边界、快照/版本水位或明确的时间差及期间变化清单。涉及暂停写入、重新备份或导出生产数据时另行审批，本轮不执行。加密对象还需密钥/KMS 的测试侧恢复方案，不能自动连接原有 KMS 或导入生产 IAM。
4. **独立配置评审**：在新目录准备专用 Compose、测试变量/秘密、镜像 digest 和本报告资源清单。禁止复用既有项目名、容器、卷、外部网络或数据路径；先用只输出资源名的 Compose 校验，再审核允许列表和防火墙设计。不打印展开后的完整 Compose 配置。
5. **先验证空环境隔离**：另行批准后创建测试网络、全新卷和 DB/MinIO，先不启动 ERP。记录新实例和挂载证据；确认出口、权限、端口、空数据目录及受控合成读写。出现未知已有内容、名称冲突、生产路径、额外网卡或出口证据不足立即停止。
6. **复核输入副本**：原始备份只读保留，工作副本再次比对 SHA-256。恢复目标是全新 MySQL 实例，因此可在其中保留 `erp` 并接纳原 dump 的 CREATE/USE；不靠全局替换库名规避风险。若确需改名，另行设计识别注释/引用/字符串的 SQL 转换并审查差异，不能修改原件。
7. **先恢复测试 MinIO 对象**：仅把获准 ERP 对象范围恢复到新实例的新测试 bucket，保持对象键；不镜像覆盖现有服务、不导入源管理账号、不自动删除额外对象。元数据中没有 bucket 列，当前 bucket 由应用配置提供（V18）；因此切换测试 bucket 需保留 object_key 并验证权限。对象版本、加密和删除标记须有明确处置。
8. **再恢复测试数据库**：管理员核对新容器 ID、项目、网络、独立空卷和实例身份，使用只在测试实例有效的临时恢复账号。输入指向只读挂载的已验证副本，不使用既有 SQL 目标/高权限账号，不带 `--force`；任何 SQL 错误停止，不自动重跑覆盖。无 USE 的旧备份也必须指定新实例中的正确空库。这里没有可直接误指现有主机端口的恢复命令。
9. **恢复后先只读验收**：检查 schema、表结构/约束、Flyway 版本/成功标记/checksum、核心表计数和孤儿引用；使用与备份版本对应的迁移资源做 validate，不 migrate/repair。旧备份缺表时不能自动迁移以掩盖版本不匹配。校验已存在权限数据时不公开认证资料。
10. **数据库/对象核对**：对 `sys_attachments` 的 `READY` 记录比对对象键存在性、大小和 SHA-256；MinIO ETag 不可当作 SHA-256。单独报告 `DELETE_PENDING`、`DELETED`、缺对象、摘要不符、无元数据对象、业务实体缺失及权限异常。只给汇总和脱敏样本，不自动删除/补写。抽样下载不能替代全量元数据一致性统计。
11. **最后批准启动测试应用与测试**：核对目标允许列表、秘密清理和测试配置，Flyway 先保持关闭。在测试副本内清除或替换源访问 token、管理员密码及其他认证资料需另行批准并留审计；不得在带有效生产凭据/敏感明细的副本上开放用户访问。先隔离健康与权限测试，再限定设备只读对账，最终才考虑试导入。
12. **收尾**：记录实际恢复耗时、缺口、RPO/RTO 和验收人。保留结果、日志、摘要及加密备份至约定期限；清理需再次核对精确项目/容器 ID/卷名/realpath 并另行批准，仅针对新建资源，禁止使用全局 prune 或通配删除。网络规则和隧道按登记逐项撤销，原始备份保留不变。

**立即中止条件**：任何目标解析为现有服务；卷/目录与既有数据重叠；SQL 输入哈希不符；缺少一致性或秘密访问批准；权限越界；磁盘/内存不足；防火墙验证失败；SQL/对象恢复错误；对象摘要不符。中止后保留证据，不能自动转用现有服务或修补生产数据。

没有配套 MinIO 备份时，可另行批准在全新实例用空对象存储、合成数据，仅验证不涉及真实附件的设备台账/预检逻辑；或对可信 DB 副本做明确排除附件的有限检查。结果必须标为“设备范围有限测试”，不是完整 ERP 恢复成功。当前四份 SQL 不含设备数据插入，亦不能代替真实设备快照用于现存设备对账。

## 7. 可复核的只读命令与预期结果

### 7.1 本轮实际执行的服务器检查类别

已执行 `id`、`uname -srmo`、`command -v docker`、Docker/Compose 版本、筛选 ps/inspect、network/volume 清单与筛选 inspect、`docker info --format`、单次 `docker stats --no-stream`、`systemctl show docker.service`、`ss -ltn`、`df -h -T`、`free -h`。远程 Python 仅用于选定路径的 stat/realpath、配置的地址/布尔摘要、启动参数允许项判断和指定备份目录的有限深度元数据检查；未执行读写业务 API。

开始时 `docker version`/`docker ps` 因 socket 权限失败，`sudo -n` 因需要认证失败；交互认证后的只读检查成功。未改变组权限或 sudo 配置。

### 7.2 管理员可以重复执行的服务器只读命令

以下为 Linux shell 命令；使用已有 sudo 管理权限，认证时不把密码放入参数或文件。Docker 管理权限本身很高，应只执行这里的筛选检查，不用完整 inspect、环境输出、`docker logs` 或未筛选 `docker compose config` 代替。

```sh
date -u '+%Y-%m-%dT%H:%M:%SZ'
sudo docker version --format 'server={{.Server.Version}}'
sudo docker compose version
sudo docker ps -a --format 'table {{.Names}}\t{{.Image}}\t{{.Status}}\t{{.Ports}}'

for c in erp 1Panel-mysql-lpKp 1Panel-minio-F2iP; do
  sudo docker inspect --format 'name={{.Name}} image={{.Config.Image}} mode={{.HostConfig.NetworkMode}}' "$c"
  sudo docker inspect --format 'ports={{json .NetworkSettings.Ports}} networks={{range $n,$v := .NetworkSettings.Networks}}{{$n}}({{$v.IPAddress}}) {{end}}' "$c"
  sudo docker inspect --format '{{range .Mounts}}type={{.Type}} volume={{.Name}} source={{.Source}} target={{.Destination}} rw={{.RW}}{{println}}{{end}}' "$c"
  sudo docker inspect --format 'project={{index .Config.Labels "com.docker.compose.project"}} service={{index .Config.Labels "com.docker.compose.service"}} files={{index .Config.Labels "com.docker.compose.project.config_files"}} workdir={{index .Config.Labels "com.docker.compose.project.working_dir"}}' "$c"
done

sudo docker network ls
sudo docker network inspect --format 'name={{.Name}} internal={{.Internal}} subnet={{range .IPAM.Config}}{{.Subnet}} {{end}} containers={{range .Containers}}{{.Name}} {{end}}' 1panel-network
sudo docker volume ls
sudo docker info --format 'root={{.DockerRootDir}} cpus={{.NCPU}} mem_bytes={{.MemTotal}} containers={{.Containers}} running={{.ContainersRunning}} storage={{.Driver}}'
sudo docker stats --no-stream --format 'table {{.Name}}\t{{.CPUPerc}}\t{{.MemUsage}}'
systemctl show docker.service --property=LoadState,ActiveState,SubState
ss -ltn
ss -lun
df -h -T / /var/lib/docker /opt /home
free -h
```

预期：当前结构仍与第 2 节相符，或明确记录差异。`ss -lun` 为部署前补充命令，本轮只执行了 TCP 监听检查；不能把它写成已通过。端口检查没有输出对应行也不是保留承诺。

待管理员在新隔离配置准备完成、且目录确认为新目标后，可只检查模型是否能解析和资源名（本轮未运行）：

```sh
sudo docker compose --project-directory /srv/erp-iso-20261021 -p erp-iso-20261021 -f /srv/erp-iso-20261021/compose.yml --env-file /srv/erp-iso-20261021/test.env config --quiet
sudo docker compose --project-directory /srv/erp-iso-20261021 -p erp-iso-20261021 -f /srv/erp-iso-20261021/compose.yml --env-file /srv/erp-iso-20261021/test.env config --services
sudo docker compose --project-directory /srv/erp-iso-20261021 -p erp-iso-20261021 -f /srv/erp-iso-20261021/compose.yml --env-file /srv/erp-iso-20261021/test.env config --volumes
```

预期：quiet 返回 0，服务仅为测试三项，卷仅为新测试卷。解析成功不能证明卷、网络或配置安全；随后必须逐项审查第 5 节，且仍不执行 up/create/start。

## 8. 下一阶段只读设备台账对账

### 8.1 数据来源与业务口径

- 用户已确认 `local-data/弘毅教具存放位置共享表格(1).xlsx` 与根目录现有文件是同一份台账，提示中的目录未更新；后续使用实际路径 `F:\codexerp\弘毅教具存放位置共享表格.xlsx`，路径问题已解除。本轮重新计算该文件 SHA-256 为 `69C1BAD10D7A2F1A0AB34FE506A4107D3CCB383FD7BB825B6A68479536B17452`，与上一阶段映射报告一致，因此沿用其已核验的 195 条有效记录、38 行空白和 17 个地点。没有重新解析单元格或导入数据。
- 明确台账截止时间、ERP 快照时间、产权/设备状态/学校覆盖范围，确认是否仅为当前位置快照。不同日期的差异可能是业务变化，不能直接判定错误。
- 此文件不能推导采购价格、库存交易、审批或历史数量变化；台账 195 行也不等于当前应增加 195 件库存。

### 8.2 现有模型与读取范围

复用 `asset_devices` 及 `md_products`、`sys_user`、`sys_department`、`wh_warehouses`。证据：V1/V2/V4/V5/V7/V8/V10 迁移、`entity/AssetDevice.java`、`mapper/AssetDeviceMapper.java`。设备编号有唯一约束，但其 `utf8mb4_unicode_ci` 排序规则不等于逐字节身份确认；查询 `device_code = 参数` 不足以判定完全一致。

设备有关联物资、用户/保管人、部门、仓库，另有预留 `location_id`；当前没有对应地点主表/位置变更模型可直接把学校名称绑定为地点。人员同名、学校实体性质、“可旺”的产品语义仍按映射报告待业务确认。不得为了对账创建新物资、账号、学校或仓库。

先在**已证明隔离且另行获准连接的可信恢复快照**上使用只读账号。仅授予必要列/表的 SELECT，不复用现有高权限账号；禁止 CREATE/TEMPORARY TABLE、DML、DDL、锁定查询及生产连接。对账读取保持同一只读一致性事务，在内存保存源行和 ERP 关联候选，限制分页与总量；大规模数据需单独审核资源预算，不从默认应用 profile 运行。

### 8.3 查询设计示例（未执行，不含真实记录）

```sql
-- 仅在独立测试连接已核实后使用；不在现有 3307/3306 运行。
SET TRANSACTION ISOLATION LEVEL REPEATABLE READ;
START TRANSACTION WITH CONSISTENT SNAPSHOT, READ ONLY;

SELECT COUNT(*) AS device_count FROM asset_devices;
SELECT status, COUNT(*) AS device_count FROM asset_devices GROUP BY status;
SELECT COUNT(*) AS missing_product_count
FROM asset_devices d LEFT JOIN md_products p ON p.id=d.product_id
WHERE p.id IS NULL;

-- :after_id、:page_size 是客户端绑定参数，示例不是可直接粘贴的 mysql 命令。
-- 只在受控对账进程内使用完整字段，最终报告仅输出汇总/脱敏差异。
SELECT d.id, d.device_code, d.serial_number, d.asset_no,
       d.product_id, p.product_code, p.product_name, p.product_type,
       d.department_id, d.user_id, d.custodian_id, d.warehouse_id,
       d.location_id, d.status, d.updated_at
FROM asset_devices d LEFT JOIN md_products p ON p.id=d.product_id
WHERE d.id > :after_id ORDER BY d.id LIMIT :page_size;

-- 在同一快照中按必要关联 ID 读取员工号/姓名、部门代码、仓库代码和名称。
-- 不读取密码、token、电话等无关字段；设备 identity 比较在内存按原值进行。
ROLLBACK;
```

用户/部门/仓库缺失的关联完整性使用对应 LEFT JOIN 及 NULL 判断；nullable FK 只有原 ID 非空时才判断缺失。若实际恢复 schema 与源码不符，先停止并记录版本差异，不执行迁移补齐。上述 SQL 是只读设计，未验证目标兼容性或实际结果。

### 8.4 差异类别、身份规则与结果验收

每条源记录先分到一个互斥主类别，再附加产品/人员/地点映射问题标签：

1. 原编号完全一致且全部已确认业务关联一致的已有设备。
2. 编号完全一致，但产品、责任人、状态或地点不一致/关联尚未确认。
3. 只有空白、大小写、数字/文本或前导零转换后才出现候选；**不能自动认定同一设备**。
4. ERP 无匹配编号候选的记录（不是可直接新增许可）。
5. 多候选、跨 `device_code`/`serial_number`/`asset_no` 冲突或身份不确定；不能仅凭另一个编号字段碰巧相同自动确认。

ERP 有、台账没有的记录单独统计，先限定已确认的产品/产权/状态/学校范围；不能把全库其他设备算丢失。产品、人员、地点无法唯一映射作为问题标签独立汇总，避免与主类别重复相加。

原始编号/单元格类型和行号保留在受限处理结果中；原 Excel 第 18 行内部空白、第 58 行尾部空白单列人工复核。去首尾空白、移除内部空白、改大小写、数字转文本只能生成带转换类型和原因的审计候选，不能改写原值或自动合并。学校括号/空白别名也必须经业务确认。

最终只发布类别计数、关联缺失计数及少量脱敏差异：源行号、批次内随机代号、差异字段、原因、待确认动作。完整编号/姓名/学校不批量输出；内部跨文件定位可用每批秘密 salt 的 HMAC，salt 不进入报告，不能用短编号的裸哈希当匿名化。真实样本与完整候选只能在另行授权的受限位置保存。

验收：源有效数 = 各互斥主类别之和；空白行单独计；问题标签不参与主类别求和；ERP 范围内总数 = 被源确认覆盖 + 其他明确类别。195 只是准确文件再次签认后的期望数，不能硬编码为程序正确性。对账前后业务数据不变、无新库存/流水/财务/审批、无自动修复；应用 SELECT 审计与执行日志不得泄漏敏感字段。本轮没有任何实际匹配/缺失数量。

既有 `POST /api/assets/devices/location-workbook-preview` 与合成单测文件仍在；本轮未重复实现、调用或测试。其 Service 不注入 Mapper/对象存储，不持久化预检结果；此前报告记录的 XLSX 解压资源保护及 HTTP 集成测试缺口仍待解决。后续只在隔离配置下验证权限、异常、资源限制及 DB/MinIO 零业务写入，预览成功不能视为导入或对账成功。

## 9. 本轮验证结果、缺项与实施顺序

| 状态 | 实际结果 |
|---|---|
| 已执行 | Git 分支/status/最近提交/全部跟踪差异、已有文件哈希；规范和部署/运维/代码静态检查；SSH 严格主机密钥登录；服务器筛选容器、网络、挂载、Compose label、资源检查；指定配置摘要和文件权限；本地 4 份 SQL 元数据/哈希/结构；服务器指定备份目录有限范围检查 |
| 本轮修改 | 仅新增 `docs/ERP_ISOLATED_TEST_ENV_PLAN.md`；不修改已有代码、报告、配置或 SQL |
| 结束检查 | `git -c safe.directory=F:/codexerp diff --check` 返回 0；已有 14 个文件 SHA-256 全部一致，Git 清单只新增本报告；新报告 UTF-8、逐行尾部空白、EOF 换行、冲突标记、相对文档链接检查通过；本地已配置 DB 密码/MinIO 秘密密钥值未出现在报告 |
| 未执行 | 数据库/MinIO/HTTP 连接、备份/恢复、迁移、导入、容器变更、应用启动、Maven/前端构建与集成测试、回连阻断探测 |
| 未确认 | 现有环境业务性质与负责人、实际 DB/bucket 数据和权限、备份配对与可恢复性、离机副本、完整 ACL/网络策略、测试峰值配额、台账快照口径；文件路径已由用户更正且现有文件哈希与前次一致 |

新报告未跟踪，因此另执行 `git diff --no-index --check -- /dev/null docs/ERP_ISOLATED_TEST_ENV_PLAN.md`；返回 1、无空白诊断，增加 `--no-exit-code` 结果相同。未将此退出码记为 0；另以逐行检查确认新文件无空白问题。静态检索曾因 Windows 下直接传入 `V5*`/`V18*` 路径及误用 `Attachment.java` 文件名失败，随后用 `rg -g` 和 `rg --files` 定位了实际迁移及 `SysAttachment.java`，相关结构以 V18 为证据；这些检索失败不作为业务缺陷或验证通过。未运行需要外部服务的构建/测试。

优先顺序：

1. **P0：管理员签认环境归属及同机测试资源/网络方案**。依赖本报告结构证据；先评审独立配置、出口阻断、凭据与新卷清单，之后再批准创建。验收为第 3、5 节每项有实际证据，不能先启动再用连接失败代替隔离证明。
2. **P0：补齐可信业务 DB 快照、配套 MinIO 备份和恢复授权**。依赖备份负责人及时间口径；现有四份文件不足以证明当前业务可恢复。验收为来源/哈希/时间水位可追溯、对象可恢复且能在独立目标核对。
3. **P1：确认台账日期与业务映射，然后执行隔离只读对账**。台账文件已确认，仍依赖前两项及只读连接批准；验收为完整分类、18/58 行人工处理、零静默合并、数量闭合、零业务写入。之后才能评审最小模型补齐和受控试导入。

当前继续获准的范围是静态评审、离线合成测试设计和只读结构复核。容器/卷创建、端口/规则变更、数据库和对象连接、恢复、迁移、真实台账导入以及应用默认配置下的集成测试都必须等待相应前置条件及明确授权，不因本次提供 SSH 凭据而自动获准。
