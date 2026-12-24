# P0 版本与验证记录

| 组件 | 版本 | 本地验证 |
|---|---|---|
| Java | 21.0.13 Amazon Corretto | 编译、测试，release 21 |
| Maven | 4.0.0-rc-7 | 多模块 verify |
| Spring Boot BOM | 4.2.0 | 解析依赖与测试 |
| Spring Framework BOM | 7.1.1 | 统一 beans、core、web 等组件，完整应用启动通过 |
| Spring AI OpenAI / Session Advisor | 2.1.1 | 适配器编译、会话隔离；真实推理待验证 |
| Spring AI Agent / Checkpoint | 0.8.0 | AgentApiTest 覆盖图、子 Agent、工具、取消、文件恢复 |
| ArchUnit | 1.5.1 | 领域依赖白名单、循环依赖 |
| PostgreSQL / Testcontainers | 17 / 2.0.5 | 空库应用前两次变更，写入旧数据，升级后重复执行 |
| MinIO | RELEASE.2025-04-22T22-12-26Z | S3 签名读写 |
| Keycloak | 26.4.7 | 华为云 SWR 镜像，babata 域 OIDC discovery 已通过 |
| Node / pnpm | 24.22.1 / 10.20.0 | Web Studio 构建、单测和 Chromium 冒烟测试通过 |
| React / TypeScript / Vite | 19.3.1 / 5.9.3 / 7.3.8 | Ant Design 6、TanStack Query 5、keycloak-js 26 |
| Linux / Go | amd64 / 1.22.2 | P3 Go 客户端构建、竞态测试、真实进程与浏览器联调 |
| gorilla/websocket / go-keyring | 1.5.3 / 0.2.6 | 设备 WS 与凭据轮换。无头测试使用临时凭据，未验证桌面系统凭据库 |
| Playwright / Chromium Headless Shell | 1.66.1 / build 1260 | 工作台回归和独立浏览器模拟站 |
| Android SDK | API 36 | P4 预选，未构建 |

## ADR 001 运行时与兼容性

按设计 §3 采用 Java 21。原工程为 Java 27，旧版 ArchUnit 不能读取 major 71。将入口改为标准 main，显式声明 Lombok 注解处理器。实验组件限制在 adapter 和验证代码，domain 仅依赖 JDK，事件流采用 Flow.Publisher。

AgentApiTest 通过新的 FileCheckpointStore 和 GraphAgent 实例读取临时目录，验证中断恢复。未验证进程重启、并发恢复或生产存储。现有 SessionService 使用内存仓库，重启后不保留会话。LiveModelTest 默认关闭，不能将模拟模型结果视为真实提供商验证。

## ADR 002 认证边界

Web 服务作为无状态 OAuth2 资源服务器，校验签名、issuer、audience、sub 和过期时间。账号按 (issuer, sub) 唯一映射。开发环境使用 Keycloak 导入独立 realm。浏览器交互登录由 WEB-01A 实现。权限额度在 PostgreSQL 中通过带条件的 UPDATE 预留，尚未实现审批的操作拒绝执行。后台任务应传递经过校验的运行上下文，不依赖请求线程的 SecurityContext。

## ADR 003 模型与本地能力

模型提供商的 API Key 使用 AES-256-GCM 加密入库，绑定账户与服务地址。每次调用重新解析配置并检查白名单，避免同名模型跨账户共享。测试使用本地 HTTP 模拟 OpenAI 兼容端点。工具采用 networknt json-schema-validator 3.0.1 和 JSON Schema Draft 2020-12。事务内执行仅用于本地、无副作用的模拟工具。外部调用不能依靠数据库回滚撤销，后续按设计 §8、§9 引入独立执行与恢复策略。

## ADR 004 Agent 发布与解析

Agent 定义持有当前版本指针和乐观锁修订号，每个定义最多一个草稿。所有写操作串行锁定所属定义，并检查 If-Match。发布在同一事务内追加不可变快照、删除草稿和更新指针。版本表用触发器拒绝更新及删除，切换版本仅更新指针。版本按 Long 主键引用模型配置，按 code@version 引用能力，不保存密钥和授权凭据。解析和调试重新检查当前账户的可用模型和授权，实际调用仍经 CapabilityDispatcher。旧 CLI 的 SampleAgentFactory 与新平台的领域 AgentFactory 分开使用。

## ADR 005 交互运行生命周期

同步和 SSE 调试共用 DefaultAgentRuntime。每次运行只读取一次 Spring AI 事件源，按账户与 runId 登记活跃句柄，完成、失败、超时和取消共用一个终态出口。单消费者队列最多缓存 1024 条待发送事件并预留终态空间。工具回调只在调用期间恢复已验证的身份，重新检查凭据有效期和数据库授权。关闭 MessageAggregator 的原始异常日志，改由平台记录 runId 与固定错误码。P1 不保存交互运行检查点，resume 明确拒绝，P2 再接入持久化恢复。

## ADR 006 持久会话与历史上下文

会话固定引用账户、Agent 和版本，数据库复合外键约束归属。发送前短事务锁定会话并预留轮次、写入用户消息，模型推理期间不占用事务。终态按 run_id 和 RUNNING 条件更新，成功时在同一事务写入助手回复及用量，提交后再返回终态。每个会话最多一个运行中轮次。幂等键的作用域为会话，同一键重试返回已保存终态，不能用于重放增量。

数据库保留完整消息，模型上下文按最近优先选取最多 10 个成功轮次、合计不超过 32000 个 Java 字符，再按时间正序构造用户与助手消息。该限制用于控制初期请求大小，尚未按不同模型的 Token 窗口压缩。运行中断后的自动恢复留给持久任务阶段。

## ADR 007 API 边界

api 模块承载控制器、分页、SSE 编码和错误处理，application 负责装配。ArchUnit 限制 api 直接访问数据库。无状态 Bearer 接口不使用 Cookie 认证，Spring Security 的认证和授权失败与 MVC 共用同一个错误编码器。请求标识由服务端生成，不回显用户提交的请求标识或底层异常信息。

分页以 cursor/limit 为主并兼容 page/size。临时测试与取消使用 Caffeine 进程内短期防重，持久会话与能力调用仍由数据库保证幂等。P1 SSE 可返回已结束运行的终态，持久事件日志及 Last-Event-ID 补发属于 P2。

## ADR 008 手机录音、私有资产和纪要发布

P4 在 device 模块扩展现有设备通道和 ExternalApproval，复用任务等待、审批摘要和 CapabilityDispatcher。录音与发布分别使用独立运行。首版内置 meeting-notes@1，固定服务端模型及处理地址的版本标识，配置改变时停止旧运行。转写使用分段作业轮询，模拟模式不对外发送数据。飞书使用单账户自建应用，逐次审批，不启用预授权或多租户 OAuth。

Android 客户端使用原生 Java、OkHttp 4.12 和本地 SharedPreferences 命令日志，凭据由 Android Keystore 保护。分片使用 MinIO Java 9.0.2、OkHttp JVM 5.3.2。临时地址只允许覆盖指定分片，成品由服务端校验后单独写入。服务端组装需预留单文件大小的临时空间。录音最长受 256 MiB 和四小时运行期限约束。保留期默认七天，可选一至三十天。暂存区应配置独立的过期策略作为异常清理的补充。

## ADR 009 动态编排、画布与本地创作

- 使用 FlowGram Free Layout Editor 1.0.16。原生 v2 保存 FlowGram 文档，由可选执行器运行。工具与 Agent 工作流保留 v1 受限 DSL。嵌套团队在调用事务中冻结并展开，共享一个运行、截止时间和 Token 账本。每层批量加载版本，按定义 ID 识别循环。
- 保留不可变运行快照，按已完成的 Planner 和 Evaluator 输出重建执行图。步骤使用轮次前缀。迁移 019 保留账户和运行外键，在提交时检查新步骤所属版本，防止递增运行版本覆盖历史步骤。
- 创作能力通过版本授权和作业 ID 对接独立 Linux 进程。私有目录须支持原子重命名和文件锁。作业目录按 UUID 隔离，步骤仅存引用和摘要，回执事务按运行和步骤跳锁。数据库与目录需同时保留，当前不做自动清理或多主机分发。取消后忽略迟到结果，已提交到外部服务的作业可能继续执行。
- 本地验证使用 CPython 3.11、Pillow 13.0.0、Blender Python 4.3.0、NumPy 1.26.4、FFmpeg 6.1.1。FFmpeg 固定模板合成无声单镜头。Blender 从图片生成纹理浮雕后重新导入 GLB，测量副本按位置合并接缝顶点，保留原始交付文件。ComfyUI 使用接口模拟验证提交、轮询与恢复。未验证真实推理、多视图重建、空心化、配音、字幕或第三方视频模型。

## ADR 010 任务提案与只读能力目录

- 迁移 027 新建 task_proposal，不回填历史任务。B1 创建场景以账户、来源会话和来源消息唯一定位当前草稿。澄清修订复用提案 ID，提交后禁止改写。提案修订与 B2 任务修订独立。
- 账户由认证上下文确定，会话与消息的归属由可信会话调用方核验。task 不直接访问 conversation 仓库。提交回执与提案同表，按修订、规范化 JSON 摘要和任务 ID 核对重放，通过组合外键约束所属账户。B1-03 负责在同一事务完成提交预检、创建任务和登记回执。
- capability 定义候选与查询接口，task 在设备网关所在进程批量读取现有 Agent、模型、设备及工具描述。复用内置工具的静态定义和设备在线规则，不进行上游探测、工具注册或推理。仅返回白名单字段，模型凭据、地址、系统指令和设备会话均不进入候选。
- 当前按单用户少量设备设计，在账户范围加载后匹配并限制结果数。候选不能作为授权凭证，执行前必须重新核验绑定、版本、可用性与授权。ACP 只声明文本轮次。
