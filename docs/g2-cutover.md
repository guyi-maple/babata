# G2 切换与历史查询（历史记录）

> 以下说明对应基线重建前的代码，需使用 Git 历史版本 `aa19788` 复现。现行版本仅支持[空库初始化](../README.md#数据库初始化)，不再执行 033，也不创建已下线来源的专表。

本次变更影响主助手提案、触发执行和旧来源的写入口。迁移 033 在数据库事务中隔离旧任务。没有接入生产数据库，不假定任何账户已经完成切换。

## 切换清单

|对象|切换前盘点|切换后核对|
|---|---|---|
|任务与触发器|按账户核对 task、task_revision、task_trigger、recruitment_plan 和 task_run，记录状态、修订、下次触发、原触发键与输入摘要|原来源活动任务变为 PAUSED，计时器 disabled，旧计划 stopped。原表达式、配置、运行与其他来源状态保留。来源不明不得猜测替换|
|旧接口|停止 POST /delegations/recruit 和 /tasks/{id}/recruitment 下的导入、消息、决定与撤权写入，撤下旧页面|不再注册旧路由。任务中心只读查看。GET /tasks/{id}/archive 按原记录 ID 升序返回归档，limit 1–100，offset 从 0 开始|
|提案与审批|核对 task_proposal 的来源、摘要、任务号及运行号，task_wait 的审批、消费、到期和等待状态，recruitment_item 的待处理状态|已提交卡片重放原回执。已下线来源与缺少目标指纹的旧流程卡不能再次批准。原草稿和待审批项只作证据，不迁移授权|
|资产|按账户核对 artifact、meeting_record、运行步骤的文件引用、私有目录与对象存储，记录件数、大小和摘要|旧来源正文和草稿在归档中按账户读取，文件仍用原受控下载路径。迁移不移动或删除文件|
|操作与回执|核对 capability_invocation、gateway_call、device_command、mock_receipt、task_progress 和旧记录 receipt，按原操作键区分已确认、未决与结果不明|保留原回执及外部关联号。结果不明只查原操作，禁止换键重新提交。清点任务收发箱及未消费事件，防止双投递|

## 顺序和回退

1. 暂停旧服务的写流量、设备投递及调度，等待进行中的调用结束或登记未决记录。单独记录已获授权的切换窗口、备份位置与责任人。备份数据库、文件、密钥与原部署包。
2. 在隔离副本运行最新任务端，设置 `babata.tasks.enabled=false`，不接真实外部来源。核对上表，再运行 `mvn clean verify` 和 `python3 scripts/check-core-package.py`。TaskMigrationTest 在临时 PostgreSQL 上升级至 032，装入旧记录，重复升级并检查原始配置、暂停、回执和未受影响的任务。该测试不替代生产备份演练。
3. 先升级任务端，再升级会话端和工作台，分别核对两个账户的权限、归档和历史。仅恢复仍有授权的入口。旧任务不可直接恢复，需用现有可执行能力发起新提案。原模拟转写与本地写入仅在测试进程注入。
4. 回退时先停新派发和写流量，保留新增回执与审计。切换后无新增写入时，可恢复切换前的完整副本与匹配版本。已有新增写入时先导出差异并逐项对账，禁止用旧快照直接覆盖。旧包必须保持旧写路由封锁和调度关闭，确认没有重复投递或错配后才恢复经授权的任务。不得删除 Liquibase 历史或对旧审批自动放行。

## 开发验收

- `SecurityIntegrationTest.g2ArbitraryCapability` 用随机命名的测试提供方从对话创建即时、定时和事件任务，核对重放、撤权与独立账户。
- `g2AsyncReceiptReusesOperation` 核对异步回执。等待期间释放执行线程，重新领取按原操作键查询。
- `babataIndependentServicesUseAuthenticatedSdk` 独立启动两端，使用内置能力核对服务身份和重复确认，不加载测试能力。
- `CoreBoundaryTest` 与 `ArchitectureTest` 检查依赖、生产源码和打包输入。包检查脚本另查各模块 JAR 与组合包内项目依赖。保留旧 SQL 和数据库映射，图编译的存量专用规则按 G3 处理。
