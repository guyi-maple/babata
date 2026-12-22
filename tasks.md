# Babata 第一阶段任务

依据 [设计 §18](docs/Degsion.md#18-实施路线与编码任务)。P0 验证技术，P1 交付可调试的单 Agent 平台。按依赖推进，独立项可提前验证。只有验收通过才勾选。每项随实现更新测试、README 和涉及的 ADR。

## P0 技术验证

- [x] BOOT-01a 构建基线。集中管理 JDK、BOM、插件及 AI 依赖，修复失效的测试引用。全模块 mvn verify 通过。
- [x] BOOT-01b 工程约束（01a）。增加 CI、ArchUnit 和源码规范检查。验证 domain 不引用框架、业务模块无环。
- [x] BOOT-02a 环境（01a）。Compose 提供 PostgreSQL、S3、OIDC。本地启动后验证数据库连接、对象读写、认证发现端点。
- [x] BOOT-02b 迁移（02a）。Testcontainers 验证 Liquibase 空库、重复启动及旧库升级，保留历史数据。
- [ ] AG-01a 兼容性（01a）。记录 JDK、Maven、BOM、Node、pnpm、设备 SDK 矩阵。用 Scripted 和真实模型验证 ChatClientAgent 事件、取消和会话隔离。
- [x] AG-01b 实验接口（AG-01a）。运行 ModelGraphAgent、GraphAgent、subAgent、Tool、Checkpoint 恢复示例。记录不可用能力及替代方案，区分内存恢复与重启恢复。

## P1 平台底座

- [x] DOM-01（01a、AG-01a）提取无框架 domain。定义 UUID、版本引用、RunContext、AgentRuntime 和 Factory 契约，测试上下文隔离。
- [x] SEC-01（DOM-01、BOOT-02）接入 OIDC、OwnerContext、Grant、Policy 和 SecretRef。伪造 owner、跨用户读写、未授权工具均拒绝。
- [x] MODEL-01（SEC-01）新建提供商和模型配置，使用密钥引用，验证连接、账户隔离和日志脱敏。按用户要求不迁移旧数据。
- [x] CAP-01（SEC-01）实现目录、Schema 校验、Dispatcher、Mock Provider 和调用记录。重复幂等键只执行一次。
- [x] AG-02（MODEL-01、CAP-01、AG-01）实现定义、草稿、发布、Registry、Factory。已发布版本不可改，历史版本可解析。
- [x] AG-03（AG-02）实现运行时、事件与 ToolCallback 适配。调试单 Agent，验证工具授权、用量、取消及唯一终态。
- [x] CONV-01（AG-03）持久化会话、版本绑定、消息和用量。重启可查看，切换版本不影响旧会话。
- [x] API-01（CONV-01）按 §14 实现 REST、SSE、错误响应和取消接口，集成测试覆盖鉴权与事件顺序。
- [x] WEB-01A（API-01）实现登录、模型测试、Agent 编辑发布、工具授权、会话调试和用量展示。
- [ ] TEST-01（WEB-01A）自动化演示从登录到发布、调用 mock 工具、查看用量及越权拒绝。记录启动步骤和测试结果。

P2 再引入持久任务、审批、Outbox、事件重放和编排。设备与插件按后续阶段推进。

## 执行记录

### 2026-12-22

- BOOT-01a/b 已通过本地 Java 21 全模块验证。CI 已配置，远端尚未运行。补齐原 DispatcherTest 引用的结果接收判断，未接入任务调度。
- BOOT-02a 使用指定的华为云 SWR Keycloak 26.4.7 镜像重新拉取并创建容器。运行 deploy/compose/check.sh 验证 PostgreSQL、MinIO 读写和 OIDC issuer。尚未接入应用登录。
- BOOT-02b 保留仓库原 002，新增 003 迁移 agent.type。MigrationTest 覆盖空库、旧数据升级及重复执行。
- AG-01a 进行中。脚本模型、终态事件、会话隔离和取消已通过。未配置真实模型，LiveModelTest 跳过。见 [版本矩阵](docs/version-matrix.md) 和 [运行说明](README.md)。
- AG-01b 已验证两个图实现、子 Agent、工具和文件检查点跨实例恢复。未验证进程重启。
- DOM-01 已提取独立契约并测试跨 owner、跨 run 拒绝。旧运行链路接入留给 AG-02/03。
- 本地 mvn verify 共 11 项，10 项通过、1 项跳过。使用可写的临时 Maven 仓库，测试时关闭 Ryuk，由测试显式关闭容器。下一步推进 SEC-01，补验 AG-01a。

### SEC-01 安全基线

- 新增 security 模块和 004-security 迁移。API 使用无状态 JWT 验证，GET /api/v1/me 通过 issuer 与 sub 解析账户。CLI 改为 cli profile 显式启用。
- 授权只支持明确的只读范围。账户、scope、资源、来源、数据范围、审批状态、有效期、撤销、额度均在同一条 SQL 中检查。两个并发请求竞争一次额度只有一个通过。SecretRef 按账户隔离环境变量。
- Spring Framework 统一为 7.1.1，解决完整启动时缺失 PropertyPathDepthExceededException。JDK 21 下 mvn verify 共 14 项，13 项通过，LiveModelTest 因未配置真实模型跳过。
- 使用指定 SWR 镜像验证 babata 域发现端点及 S256 授权请求可打开登录表单。API 集成测试使用临时 RSA 签名和本地 JWKS，未执行真人登录。测试 Compose 实例已清理。
- MODEL-01 使用新表和账户隔离的 SecretResolver。CAP-01 负责在调用实际工具前执行 PolicyEngine。交互登录留给 WEB-01A。

### MODEL-01 和 CAP-01

- 按全新项目实施，不导入历史记录。001 和 005 建立使用 BIGINT 主键的提供商和模型配置，使用 owner 复合外键。只有别名入库，移除旧实体、明文读取和全局按名称缓存。CLI 使用独立环境变量。
- 本地 OpenAI 兼容模拟端点验证连接成功、无效密钥、地址限制、重复命名和跨账户访问。构建日志和 HTTP 响应未包含测试密钥或模拟上游错误。尚未调用真实模型。
- 006 增加账户能力目录和调用记录。用户可显式启用只读 mock.weather。JSON Schema 校验输入输出，同一授权的并发重试只扣一次额度、保存一条记录。不同参数复用键返回 409，撤销授权后禁止重放。
- JDK 21 和临时 PostgreSQL 下 mvn clean verify 共 16 项，15 项通过，1 项 LiveModelTest 跳过。未修改开发库或正在运行的服务。
- 下一项 AG-02，版本定义、草稿、发布与 Registry/Factory。AG-01a 仍待真实提供商验证。

### AG-02 单 Agent 发布与调试

- 新增 007 变更、AgentRegistry、ChatClientAgentFactory、授权工具回调和 Agent 管理接口。支持创建、草稿保存、发布、版本查询、切换历史版本和同步调试。接口示例见 [README](README.md#agent-草稿发布和调试)。
- PostgreSQL 集成测试验证两个并发发布仅一个成功、重复写入冲突、已发布快照不可修改、V2 发布后仍可用 V1 调试、切换版本以及拒绝跨账户访问。撤销授权后调试和发布均失败，未发布草稿保留。
- 本地模拟 OpenAI 兼容端点触发 mock_weather，经授权网关执行并返回结果，数据库记录一次调用。JDK 21 下 mvn clean verify 共 17 项，16 项通过，真实模型测试跳过。未变更本地开发数据库。
- 下一项 AG-03，统一运行时、流式事件、工具调用跟踪、用量、取消及唯一终态。AG-01a 真实提供商验证仍待配置。

### AG-03 交互运行时

- 同步和 SSE 调试共用 DefaultAgentRuntime。新增 POST /api/v1/agents/{id}/test-runs/stream 与 POST /api/v1/runs/{id}/cancel，示例见 [README](README.md#agentruntime-与流式调试)。
- 验证文本增量、工具开始与完成、模型报告的累计用量、终态唯一性、超时、跨账户拒绝、重复启动及取消。流式测试通过本地模拟 OpenAI 端点发出工具调用，未访问真实付费模型。
- JDK 21 下 mvn clean verify 共 20 项，19 项通过，LiveModelTest 跳过。独立取消测试中框架记录预期中断。检查构建日志未发现测试密钥或模拟上游错误正文。
- 当前只管理进程内活跃运行，不支持检查点恢复、断线重放或持久化用量。下一项 CONV-01 持久化会话、版本绑定、消息和用量。

### CONV-01 持久会话、消息与用量

- 新增 conversation 模块和 008 数据库变更。会话绑定 Agent 版本，提供列表、详情、分页消息、普通发送、SSE 发送及用量汇总。[调用说明](README.md#持久会话)
- 通过同一个临时 PostgreSQL 库先后启动两个 Spring Boot 应用实例。验证重启后消息和用量可查、旧会话仍用 V1 续聊、新会话使用 V2 且上下文独立。
- 验证跨账户拒绝、同键重试、并发冲突、取消与失败后续聊。失败或取消的轮次不进入模型历史，不保存未完成回复。上下文默认选最近 10 个成功轮次，合计最多 32000 个 Java 字符。
- JDK 21 下 mvn clean verify 共 21 项，20 项通过，未配置真实模型的 LiveModelTest 跳过。验证使用模拟模型及临时数据库，未重启开发服务。
- 下一项 API-01，统一 REST、SSE、错误响应和取消契约。

### API-01 REST 与 SSE 接口约定

- 提取 api 模块，统一安全过滤链和 MVC 错误体、X-Request-Id、分页和 SSE 编码。模型测试、Agent 调试及取消支持可选幂等键，缓存仅在单进程内有效。详见 [HTTP 接口约定](README.md#http-接口约定)。
- 验证未认证、无权限、参数错误、资源隔离、冲突、上游失败、游标翻页、SSE 建连前错误、事件顺序及唯一终态、跨账户取消和同键重试。P2 再提供持久运行事件补发。
- JDK 21 下 mvn clean verify 共 22 项，21 项通过，LiveModelTest 未配置真实模型跳过。构建日志未出现测试密钥或模拟上游错误正文。测试仅使用临时数据库和本地模拟模型。
- 下一项 WEB-01A，登录、模型配置与测试、Agent 发布、工具授权、会话和用量页面。

### WEB-01A Web 工作台

- 新增 [Web 工作台](README.md#web-工作台)，支持 Keycloak PKCE 登录退出、模型连接测试、工具授权和试运行、Agent 草稿、发布、切换版本及调试、流式对话、停止、历史与用量。
- Node 24 下锁文件安装、3 项 SSE 单测、类型检查和生产构建通过。CI 增加前端单测和构建。
- Chromium 生产构建冒烟测试通过。使用独立 PostgreSQL、Keycloak、Spring Boot 和本地模拟模型，验证草稿重开、两次发布、切回 V1、9 Token 用量、取消、手机历史回看、刷新与退出。未调用真实模型。
- 下一项 TEST-01，补齐自动准备隔离环境、Agent 调用模拟工具和跨账户越权拒绝的端到端演示。
