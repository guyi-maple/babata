# G7 存量任务切换

## 迁移范围

现行库由 Liquibase 追加 003-archive-source，仅增加归档来源键、唯一索引和负编号序列。空库无需安装扩展。旧 001–033 与新 001-baseline 有同名表，采用隔离副本离线导入，禁止在旧库直接运行新基线。旧版本的业务表名只出现在离线工具、测试和历史说明中。

[导入脚本](../scripts/g7/import.sql) 用 issuer 与 oidc_subject 精确匹配已核实的目标账户，保留任务号。缺账户、外键不匹配、任务号被其他任务占用或同来源记录内容变化时整批失败。旧环境的执行目标和许可没有可自动验证的等价关系，所以所有旧任务均只读。已完成、取消和归档的保留终态，其余暂停。需要继续时由用户核对目标和参数，重新发布、绑定并确认新提案。

| 来源 | 目标及复核方式 |
|---|---|
|任务、修订、触发器、进度、已关联任务的提案|任务中心展示原目标。原始状态、表达式、进度键和审批参数在只读归档中，执行表不接收旧定时器|
|旧计划、条目、会议和资产|按账户和任务关联，资产经同账户会议关联。保留正文、回执、对象键、大小、摘要和保留期限|
|运行、步骤、尝试、检查点、等待、设备命令、设备调用、模拟回执、有关联运行的网关调用|归档保留触发键、操作键、摘要、状态及外部关联号。无任务关联的调用、收发箱及未提交提案留在隔离备份中单独盘点|

在任务中心或 `GET /api/v1/tasks/{id}/archive?limit=50&offset=0` 分页核对。每条记录含来源表与原编号、原记录和 PostgreSQL 17 UTC 下 JSONB 文本的 SHA-256。用数据库核对摘要，避免浏览器重排字段和舍入大整数。导入仅复制文件元数据。文件原件在原私有存储按原授权及保留期限管理，不为对象键生成公开地址。敏感内容导入前核对访问范围、删除期限与授权，隔离副本也要按期清理。

## 操作与回退

1. 关闭旧写入口、消费者、设备投递、定时器和新端调度。排空在途请求。用 `pg_dump -Fc` 备份两端，单独备份文件、对象、密钥和应用版本。按账户登记未决调用及事件游标。未知写入只能向原目标按原操作键对账，无法确认则保持暂停。
2. 在隔离库恢复旧备份。早于 033 时先用旧版 `aa19788` 升到 033。仅在该副本执行 `ALTER SCHEMA public RENAME TO legacy; CREATE SCHEMA public;`。限制 legacy 仅迁移角色可读，应用角色不得拥有旧表。将目标库完整备份恢复到新的 public 并由现行 Liquibase 升到 003，或用现行空库初始化并预建已核实的账户。停服后用迁移角色运行 `psql -X -d 隔离库名 -f scripts/g7/import.sql` 两次。脚本短暂独占目标表，在事务内关闭并恢复任务事件触发器。
3. 按账户比对来源数量、原编号、进度键、回执与资产字节摘要。检查无旧运行、审批、授权或投递进入执行表。只将验证过的 public 发布到干净目标库，保留 Liquibase 历史。先开只读查询，确认隔离后仅开放新端调度，用已授权的新任务验证相同事件键只有一条运行和一份回执。缺扩展继续暂停。
4. 回退先关闭新端并保存新增回执与审计。无切换后写入时恢复匹配的原库、文件和程序，保持调度关闭并比对摘要。有新写入时先核对差异和未知操作，禁止直接覆盖或双开调度。

## 2026-12-24 开发验收

从根目录执行以下命令。演练需要 Git 对象 aa19788 和本地 Docker，使用无外网的临时 PostgreSQL 17，不连接现有数据库。

```sh
bash scripts/g7/rehearse.sh
mvn -pl application -am clean package '-Dtest=SecurityIntegrationTest#b2Progress+manualRunPinsVersionsAcrossConcurrentRequestsAndRestart+g7ReadOnlyArchive+g2ArbitraryCapability+g2AsyncReceiptReusesOperation+babataIndependentServicesUseAuthenticatedSdk+g4PersistentSpec+g4LateReceipt+creativeWorkflow+g1GatewayContract,CoreBoundaryTest,TaskMigrationTest,ArchitectureTest,SourceLayoutTest' -Dsurefire.failIfNoSpecifiedTests=false
python3 scripts/check-core-package.py
(cd clients/desktop-worker && go test ./... && go test -tags engineering ./...)
(cd web-studio && npm test && npm run build)
```

- 实际执行了旧版 SQL、备份恢复、现行 SQL、双次导入和摘要冲突回滚。两个同 subject 不同 issuer 的账户调换编号，2 个任务、12 条归档，新增执行、审批、授权和投递均为零。恢复到另一库后 12 张表摘要一致。另以 Liquibase 测试现行空库和重复启动。HTTP 测试读取非空历史、异账户 404、激活和改参启动 409。
- 实际启动独立服务并通过鉴权 SDK 调用，验证内置时间能力、版本固定、重启后原键对账和回执。13 个 Maven 模块及打包依赖、Web 和 Worker 源码、Compose 镜像声明和安装输入通过检查。仓库没有自建默认 Dockerfile，未扫描第三方镜像内部。默认桌面构建排除单文件修改，缺适配器拒绝加载相应配置。
- 模拟部分使用测试模型、随机命名 Provider、测试 ACP 子进程及外部 [文件队列清单](../clients/creative/contracts.json) 的模拟 Worker 回执。验证即时、定时、事件重复提交、异步重领、调用记录、附件访问及撤权。旧库使用合成数据，归档演练与新入口派发测试分别执行。
- 暂缓项仍按 [V1–V8](../tasks.md#暂缓验证) 管理，未连接生产库、真实业务平台或生产对象存储。
