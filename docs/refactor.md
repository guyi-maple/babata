# Babata 重构计划与进度

以 [总体设计](design.md) 为验收依据。单实例私有部署，复用单体工程与账户、设备、资源和任务领域实现。使用空库初始化，用户自行处理旧数据库。下文 Java 路径相对 [业务根包](../src/main/java/cc/guyimaple/project/babata/)。阶段 0 至 9 的 49 项均已完成。环境依赖用例的跳过情况见文末验证记录。

## M1　会话内自主执行

### 0. 建立基线

- [x] 核对 pom.xml、Spring AI 2.1.1、Spring AI Agent 与 checkpoint 0.8.0 的本地源码。现有 ChatClientAgent 已支持原生工具循环，AgentTools 要求名称、描述及可映射的输入类型。
- [x] 运行 Maven 基线、桌面 Worker 测试、Web 构建及工作台测试，记录失败环境与用例。端到端另跑 StudioE2eIT。
- [x] 用脚本模型验证流式工具身份和子 Agent 参数，参见 babataCallsClockWithoutCreatingTask、agentDelegationUsesOnlyCurrentPublication。
- [x] 验证框架图恢复并检查 Spring AI MCP 与已选版本的兼容性。Spring AI BOM 2.1.1 对齐 OpenAI 和 MCP，SDK 由框架引入 2.2.1。
- [x] 验收：基线可复现，框架替代边界有测试支撑。

### 1. 能力目录和授权

- [x] 将 device/service/impl/CapabilitySearchImpl 的统一目录职责迁至 capability，保留来源、ref、版本和绑定摘要。将 CapabilityCandidate 从 HTTP 响应分离为内部 DTO。
- [x] 让 agent/config/AgentConfiguration、ChatClientAgentFactory 使用当前定义的 capabilityRefs，装配 Spring AI ToolCallback 前过滤，调用时复核。普通 Agent 默认不授予外部能力，Babata 受账户授权约束。
- [x] 统一 DeviceTools、ResourceTools、BuiltinToolCallback 的可见性与执行校验，固定任务不继承会话权限。
- [x] web-studio/src/Agents.tsx 提供能力选择，空列表只允许文本。
- [x] 验收：草稿、发布、会话、任务中未选能力不可用，撤销后立即拒绝，跨账户、同名设备及陈旧绑定不误投。

### 2. 移除业务额度

- [x] 修改 CapabilityGatewayImpl、ResourceInvocationsImpl、CapabilitySearchImpl 和 Workbench.tsx，去掉发布次数、耗尽状态和派发扣减，保留授权修订与目标检查。
- [x] 调整 CapabilityDispatcherImpl 团队授权、TaskProgressImpl 的审批和撤销。PlanCompiler、DynamicPlan、TeamGraph、PlanServiceImpl 不再配置调用额度。
- [x] 将 BudgetedChatModel、ExecutionJournalImpl、ManualTaskServiceImpl、DelegationServiceImpl 及 Tasks.tsx 的总预算改为仅记录实际用量，复用 Spring AI usage 事件。
- [x] 同步 run-control.openapi.yaml、请求、响应、测试及 Liquibase。用户选择自行删除旧数据库。直接更新 001-baseline，不提供迁移，不连接旧库。
- [x] 验收：新授权可反复调用，无余额配置，撤销后拒绝。保留超时、取消、单次模型参数、幂等和未知写结果。

### 3. Babata 原生工具调用

- [x] 让 AgentConnectorServiceImpl.babata 使用 ChatClientAgentFactory 的授权工具装配。系统指令及历史沿用单次 Prompt 装配。
- [x] 检查框架历史装载。ChatClientAgent 0.8.0 从 ExecutionContext 取得 Conversation，首轮以 promptInput 传入历史，框架维护后续工具轮次。验证多轮历史仅出现一次，不叠加记忆 Advisor。
- [x] 用 Spring AI 工具表达查询、提案、暂停、取消等操作，复用 DelegationService 的校验、确认与任务卡。BabataPlanner 作为每轮独立的 task_request 回调接收参数，returnDirect 结束推理，ConversationServiceImpl.planned 在认证上下文中处理。普通文本包含 JSON 也不进入任务分支。
- [x] SpringRunHandle 单次消费 AgentRun 事件，仅转发根运行的文本与工具进度。Chat.tsx 复用现有事件展示，子助手中间文本不拼入主回复。
- [x] 补测模型不支持工具时的错误提示。
- [x] 验收：直接回答、查询、连续只读调用不创建任务，定时需求只在确认后建任务。审批接通前不得放宽写操作。

### 4. Agent 作为工具

- [x] PublishedAgentTools 通过 AgentTools.asToolCallback 暴露已授权的普通助手，使用父运行选定的模型修订，派发时重查连接器、绑定和授权版本，禁止自调用。
- [x] 通过 AgentRegistry.version 解析已发布且允许委派的版本，使用业务输入和独立系统指令，禁止把完整 Prompt 作为工具输入。
- [x] 显式图走 AgentNodes.subAgent。调整 CapabilityGatewayImpl.startBackgroundRun 分流，保留后台启动和 AcpGateway 协议。
- [x] 传递必要上下文，取父子授权交集，按当前调用链拒绝递归，允许后续独立调用。
- [x] 验收：查设备后委派分析助手并在原会话返回，无持久任务。子 Agent 不能扩大权限或读取无关会话。

### 5. 审批、中断与恢复

- [x] 用 ToolCallInterceptor 对接网关审批，InteractionRequiredException 表达中断，SpringRunHandle 转发 RunInterruptedEvent，DefaultAgentRuntime.resume 支持恢复。
- [x] 在 ConversationServiceImpl 将中断映射为待审批卡。Chat.tsx 显示原设备、能力、输入和风险，仅提交决定和不可变调用编号，恢复时从服务端载入参数。
- [x] 持久任务沿用 TaskCheckpointStore 和执行日志。交互调用使用同一 CheckpointFeature 与 ResumeState 序列化方式，通过 InteractiveCheckpoint 和 conversation_turn 关联原账户、调用、目标、参数、版本和决定。固定任务和 API 仍在业务入口校验。
- [x] 验收：确认、拒绝、重复提交、撤销、等待期间重启均有回归测试。已发送但回执丢失的写操作返回 UNKNOWN_EFFECT，不自动重发。

## M2　设备与持久任务

### 6. 通用设备接入

- [x] desktop-worker 新增 -reads 配置，允许明确声明的固定只读 CLI、可带枚举参数的 stdio MCP 和固定地址 HTTP GET，配套 contracts、设备目录和本地测试。详见 [配置示例](device/README.md)。
- [x] 扩展 docs/device/v1.schema.json、客户端 HELLO 和 CAPABILITIES_UPDATED，传递描述、输入输出契约和操作影响。保留现有配对、启用、心跳、撤销和 ACP 事件。
- [x] clients/desktop-worker 支持预配置 CLI 参数、固定 HTTP 目标和官方 Go MCP SDK 1.9.1 工具发现。每次调用核对本机选择和 readOnlyHint，构建需 Go 1.25+。凭据留在本机，禁止从模型接收任意程序或目标地址。
- [x] DeviceTools 按设备声明的参数契约生成 ToolCallback，保留浏览器和 Android 语音，Agents.tsx 可选择设备引用。
- [x] 工作台展示参数契约和操作影响，补充通用带参设备测试。
- [x] 验收：本机 CLI、stdio MCP、回环 HTTP、ACP 均能从目录调用。断线、撤下或重新配对后旧引用不误投。

### 7. 调度与任务

- [x] singleTimerIsConsumedOnce 验证过期输入拒绝、到期消费、无重复投递和成功完成。
- [x] ProposalTrigger、TaskProposalServiceImpl、ManualTaskServiceImpl、TaskPoller 和 Tasks.tsx 增加 AT 与 executeAt，复用 nextFireAt，同事务消费触发器并创建运行。与 Cron 的 ONCE 补执行区分。入队遇到配置冲突则暂停并保留到期点，人工恢复后再触发。
- [x] 固定操作直接走网关。需要判断时由 AgentStepExecutor 启动框架 Agent。沿用任务版本、模型快照、事件、暂停和取消。
- [x] 验收：一次性延时跨重启只运行一次，周期固定操作零模型调用，事件触发可委派 Agent，关闭会话不影响后台。

## M3　框架编排与协议收敛

### 8. 工作流

- [x] PlanCompiler 保留业务契约与引用检查，PlanServiceImpl 将已有定义映射到 GraphAgent、ModelGraphAgent 和 AgentNodes.subAgent。
- [x] 先转换确定的顺序调用与分支。固定操作节点按运行与逻辑步骤生成稳定调用标识，Agent 节点使用独立上下文。用同一组样例比较节点输出和费用记录。
- [x] 对并行汇合、WAIT_EVENT 和审批分别验证中断、进程重启和取消。重启后从检查点恢复，已完成步骤不得再次调用外部系统。
- [x] 用框架节点、图推进和事件替代 GraphServiceImpl.advance、DynamicPlan、TeamGraph 的重复机制。业务层保留定义、审批、触发与运行树。
- [x] 验收：固定顺序、条件、并行汇合、事件等待及中断恢复对照已有测试。写操作只派发一次，不能同时运行两套执行器。

### 9. MCP 和清理

- [x] 从 McpDriver.probe 开始切换。用 DirectConnection 对接受控传输，验证会话标识、协议协商、分页、流式响应与关闭。工具发现不得自动发布。
- [x] 用 Spring AI MCP Client、SDK 和工具适配器替代 McpSession 手工初始化、分页、JSON-RPC 和会话管理。保留 DirectResolver、DirectPolicy、凭据及契约校验。
- [x] 验收：directMcpResource、directHttpResource、m3HttpReplay、m3Approval、m3Cancel、任务和会话回归通过。核对设备协议与 OpenAPI。
- [x] 在替代路径通过对照验收后清理旧执行器及协议实现。旧额度字段已随空库基线删除，不执行用户数据库操作。

## 依赖顺序和切换条件

1. 阶段 1 和 2 为公共基础。阶段 3、4 先开放只读工具与受限委派。阶段 5 完成前，主助手和子助手不可直接取得未声明只读的设备回调。资源写入继续复用网关审批。
2. 阶段 6、7 复用设备协议和任务调度，可独立验证。固定操作用现有网关，单 Agent 任务使用 AgentStepExecutor。阶段 8 只处理显式编排。
3. 阶段 8 先用测试定义对照节点输出、事件顺序和检查点，再逐类切换生产入口。阶段 9 在保留受控网络传输的前提下替换平台直连 MCP。桌面本地 stdio 接入与该替换独立。

## 验证记录

### 会话、授权与设备

- selectedToolsApplyToDebugChatAndTasks 核对草稿和调试、会话、持久任务实际发送的工具列表。planningDeviceSearchTracksBindingsWithoutDispatch 验证两台设备的契约与账户隔离。
- chatApprovalRestoresOriginalTurn 从新应用上下文恢复待审批轮次，覆盖确认、拒绝、重复提交、跨账户和撤权，外部写入总共一次。declaredDeviceWaitsForApproval 验证设备投递前等待、篡改拒绝和重复提交去重。m3Approval 覆盖回执丢失后的重启对账。
- singleTimerIsConsumedOnce 在切换应用上下文后触发，下一轮轮询不再入队。babataCallsClockWithoutCreatingTask 验证即时调用不建任务，不支持工具的模型返回 TOOLS_UNSUPPORTED。

### 工作流和 MCP

- FrameworkGraphTest 验证两个并行分支各执行一次，汇合后等待审批。重建 Agent 并从序列化快照继续后，分支执行总数仍为 2。
- 生产图由 PlanServiceImpl 按冻结定义装配。框架在原事务线程推进条件边，跳过已有回执和未就绪的节点。模型步骤使用 ModelGraphAgent 和隔离的 AgentNodes.subAgent。DynamicPlan 和 TeamGraph 保留业务计划编译、权限和历史引用。并行任务沿用步骤租约，避免并发线程共享 JPA 事务。
- milestoneThreeBranches、milestoneThreeMeeting、dynamicReplan、g4ResumeOnce、g3RepairRetainsReceipts 覆盖分支、汇合、事件等待、重规划与回执复用。
- directMcpResource、directHttpResource、m3HttpReplay、m3Approval、m3Cancel、m3LocalToolApproval 通过。删除 McpSession，DirectMcpTransport 只适配受控 HTTP。McpSyncClient 负责协议协商、分页与调用。SyncMcpToolCallback 提供工具原名，调用通过 SDK 保留 structuredContent。

### 交付检查

- `mvn clean verify` 共 85 项，82 项通过，失败和错误均为 0。未配置 BABATA_LIVE_TEST 的 b4LivePlan、liveBabataDelegation 和未配置 B3_WORKER 的 b3CodexWorkers 跳过。测试使用临时 PostgreSQL。SourceLayoutTest、ArchitectureTest、CoreBoundaryTest、ConfigurationBindingTest 和 TaskMigrationTest 均通过。
- `mvn dependency:tree` 确认 Spring AI 2.1.1、Spring AI Agent 0.8.0 和 MCP SDK 2.2.1。
- web-studio 的 `npm run build`、`npm run test:workbench`、`npm run test:browser` 通过，包含审批卡展示和仅提交 callId、approved 的检查。
- clients/desktop-worker 的 `go vet ./...`、`go test ./... -count=1`、`go test -tags engineering ./... -count=1` 通过。TestLocalRead 验证固定 CLI 与回环 HTTP。TestLocalMCP 使用真实 stdio 子进程，覆盖枚举参数、额外值拒绝和只读声明检查。
- docs/device/v1.schema.json 与 docs/run-control.openapi.yaml 可解析，后者包含 39 条路径。两份文件共 107 处内部引用均可解析。validateDeviceProtocolExamples 和 `git diff --check` 通过。
- 串行执行 `mvn test -Dtest=StudioE2eIT` 通过。独立 PostgreSQL、Keycloak 和脚本模型下，Playwright 6 个场景全部通过，覆盖登录与流式对话、定时任务、等待重启和断线恢复、移动端审批、并行汇总、受控重试、Babata 确认和账户隔离。
