# Babata 会话、任务与资源接入设计

Babata 以账户为边界，将交互式会话和持久任务连接起来。用户可以在会话中获得回答、调用已发布的资源，也可以确认任务提案，由后台按触发条件创建运行。任务、工作流和会话工具调用同一资源时，共用任务网关的发布记录、额度和调用回执。

本文描述当前代码的行为。下文 HTTP 路径均相对于 `/api/v1`。

## 1. 服务边界

后端由根目录的 Maven 工程构建一个可执行 JAR。唯一入口 [Application](../src/main/java/cc/guyimaple/project/babata/Application.java) 同时加载会话和任务配置。

[业务根包](../src/main/java/cc/guyimaple/project/babata/) 下先按模块划分，再在模块内按职责分层。以任务模块为例，`task.domain` 下的 `entity`、`repository`、`dto` 和 `enums` 分别存放实体、仓库、内部数据结构和枚举。`task.web` 下的 `controller`、`request` 和 `response` 负责 HTTP 接口。服务接口位于 `task.service`，实现位于 `task.service.impl`。

各模块按需设置分层。资源接入属于 `capability` 模块，在对应层内使用 `resource` 子包。共享领域类型和持久化基类位于 `common.domain`，统一分页、事件流和异常处理位于 `api.web`。

| 业务范围 | 职责 |
| --- | --- |
| `security`、`api` | 验证身份、解析当前账户，处理通用 HTTP 请求和异常 |
| `model`、`agent` | 管理模型和智能体连接器，保存智能体草稿与发布版本，执行调试和会话推理 |
| `conversation` | 管理会话、轮次、消息与用量，解析助手输出，通过委派服务提交提案和资源请求 |
| `delegation` | 定义会话委派与任务卡的服务接口和数据结构 |
| `task`、`orchestration`、`device` | 管理委派、任务、运行、步骤、审批与调度，编译工作流和团队计划，管理设备及能力网关 |
| `capability` | 提供内置工具、能力契约、资源登记、候选生成、探测与协议执行 |
| `common` | 提供共享领域类型、持久化基类、主键生成和分页工具 |

会话服务直接调用 `DelegationService`。服务在当前用户的安全上下文中处理提案、管理请求、配置建议和资源工具调用。客户端通过 `/delegations/{id}` 查询提案，通过 `/delegations/{id}/decision` 提交决定。

## 2. 从会话到任务

### 2.1 智能体和会话

用户可配置并测试模型连接器，编辑智能体草稿，执行普通或流式测试，发布版本并激活已有版本。创建智能体会话时，服务校验并记录选定的发布版本。会话接口提供消息历史、用量查询、同步回复和 SSE 流式回复。

Babata 的名称与规划指令由系统固定。主助手和内部助手共用运行时模型偏好，通过 `POST /conversations/model/{connectorId}` 切换。任务创建后保留模型修订。外部助手仅使用设备通过 ACP 声明的模型选项。助手可以直接回答、请求澄清、查询近期委派，或根据本轮候选生成任务提案。服务端提供账户、会话和消息身份，并校验模型选中的候选。

当多个资源提供同一版本的能力时，`BabataPlanner` 检查用户原文中的完整引用或能唯一匹配的资源名称。无法区分目标时，规划器不接受该选择。

### 2.2 持久任务与运行

任务保存长期配置，运行记录一次触发，步骤记录该次运行中的执行单元。三者分别保留状态，因此同一任务可以有多次运行和独立的执行历史。

1. **创建与确认**。用户可通过 `POST /tasks` 直接创建任务，也可在会话中预览委派，再通过 `POST /delegations/{id}/decision` 确认或拒绝。委派确认和执行期间的步骤审批分别处理。
2. **触发**。提案支持立即、手动、Cron 和事件触发。定时配置可指定时区、错过触发时跳过或补执行一次，以及已有运行时跳过或允许重入。暂停和激活控制任务的后续触发。
3. **执行与等待**。工作线程领取排队步骤并维护租约。运行从 `QUEUED` 进入 `RUNNING`，可以等待事件、用户决定或重试。等待条件满足后可重新排队。信号和审批分别通过 `/signals` 和 `/approvals/{id}/decision` 提交。
4. **取消与查询**。执行中的运行先进入 `CANCEL_REQUESTED`，排队或等待中的运行可直接取消。终态为 `SUCCEEDED`、`FAILED` 或 `CANCELLED`。用户可查询运行、步骤、审计和 SSE 事件，也可对符合条件的运行发起重试。

### 2.3 工作流、团队与设备

用户在对话里描述需求，Babata 主助手澄清缺失信息，选择已有能力或生成执行计划。用户确认提案后，服务端创建任务并按触发条件执行。工作台通过任务中心展示进度和结果，运行树由 `GET /runs/{id}/tree` 返回。

服务端保留 `/workflows` 和 `/teams` 的版本管理接口。执行器只接受 `schemaVersion: 1` 的计划。历史 v2 定义保留供查询，不再进入能力目录或启动新运行。

计划编译器解析智能体和能力节点，支持条件、并行、汇合及事件等待。能力调用可指向工具、Provider、设备或资源。设备通过配对票据完成绑定，支持刷新凭据、查询 ACP 工具和撤销设备。资源使用独立的实例与操作绑定，通过服务端驱动执行。

## 3. 资源登记与版本

资源管理接口要求用户 JWT，按当前账户查询和修改数据。资源类型描述配置，能力定义描述操作契约，实例将两者连接到具体服务。

| 数据对象 | 保存的内容 | 管理接口 |
| --- | --- | --- |
| `resource_definition` | 类型键、正整数版本、配置 Schema、允许的驱动 | `POST /resource-definitions`、`GET /resource-definitions` |
| `capability_definition` | 能力键、版本、描述、输入与输出 Schema、读写属性和风险 | `POST /capability-definitions`、`GET /capability-definitions` |
| `resource` | 类型定义 ID、实例名称、配置、标签、状态和修订号 | `/resources`、`/resources/{id}` |
| `resource_access_binding` | 实例的访问模式、驱动、端点、凭据引用和启用标记 | `PUT /resources/{id}/access-binding` |
| `resource_capability_binding` | 实例与能力定义的对应关系、远端操作、参数映射和启用标记 | `PUT` 或 `DELETE /resources/{id}/capabilities/{capabilityId}` |
| `resource_health` | 执行端针对资源修订记录的探测时间、状态和错误码 | `POST /resources/{id}/probe`，详情中读取 `health` |

定义创建后状态为 `PUBLISHED`。能力的 `effect` 取 `READ` 或 `WRITE`，风险取 `LOW`、`MEDIUM` 或 `HIGH`，缺省为 `HIGH`。定义的发布仅表示该版本可供绑定，调用授权由网关单独管理。

### 3.1 实例生命周期

- `POST /resources` 创建 `DRAFT` 实例，按类型的配置 Schema 校验配置。列表支持按状态、类型键、能力定义 ID 和标签筛选。
- 修改实例、替换访问绑定、增删操作绑定及归档均以 `If-Match` 提交资源当前修订号。修订冲突时拒绝修改。
- `PATCH /resources/{id}` 可将实例设为 `ENABLED` 或 `DISABLED`。启用时必须有已启用的访问绑定和至少一个已启用操作。服务检查类型允许的驱动及每项操作的兼容性。修改已启用实例时再次检查。
- `DELETE /resources/{id}` 将实例归档为 `ARCHIVED`，保留原绑定并拒绝后续编辑。

### 3.2 资源详情中的三个判断

| 字段 | 回答的问题 | 判断依据 |
| --- | --- | --- |
| `configurationStatus` | 配置是否完整 | 静态检查绑定是否齐全、驱动是否可用且兼容 |
| `health` | 当前执行端最近一次探测结果如何 | 只读取当前资源修订的记录，状态为 `READY`、`AUTH_FAILED`、`UNREACHABLE` 或 `UNKNOWN` |
| `publication` | 该实例是否至少有一个获准调用的操作 | 网关中存在启用、绑定匹配且额度大于零的发布记录 |

登记和启用可离线完成。探测成功不会发布操作，探测失败也不会自动停用实例。资源修订变化后，旧探测结果不再显示为当前状态。

## 4. 服务端直连

访问模式为 `DIRECT`。端点使用 HTTP 或 HTTPS URL，禁止在 URL 中携带用户信息、查询串或片段。执行端按 `babata.resources.allowed-targets` 中的规则匹配驱动、完整 URL 和凭据别名，连接规则指定的 IP。规则格式为 `驱动|URL|IP|凭据别名`，多条用逗号分隔。默认列表为空。带凭据的目标必须使用 HTTPS，服务端将别名解析为 Bearer 凭据。

| 驱动 | 探测行为 | 调用约束 |
| --- | --- | --- |
| `http` | 向固定地址发送 HEAD | 仅支持 `READ` 的 GET，输入及映射均为空对象。响应必须是非空的 `application/json` |
| `mcp` | 通过 `streamable-http` 建立会话并列出工具 | 调用前确认工具存在，再执行 `tools/call`。优先读取结构化结果，否则接受单个文本内容并作为字符串返回 |

执行服务在短事务中读取资源、访问绑定、操作和契约快照，在事务外访问远端。输入必须是符合契约的对象。参数映射支持用 `rename` 重命名字段、用 `constants` 补充常量，目标字段重名时拒绝执行。返回值按输出 Schema 校验。

资源的 `config.timeoutMs` 默认值为 5000，实际值限制在 100 至 60000 毫秒之间。每个 `ResourceExecutionImpl` 实例允许同时派发 16 个资源调用，槽位用尽时返回 `BUSY`。探测按执行端标识保存，`babata.resources.executor-id` 默认为 `Server`。

## 5. 能力发现与发布授权

`ResourceCatalogImpl` 从当前账户已启用的资源中读取有效访问绑定和操作，生成 `RESOURCE` 候选。候选包含资源目标、输入输出契约、风险、影响范围和绑定摘要。

| 标识 | 用途 |
| --- | --- |
| `ref` | 以 `resource/{resourceId}/{capabilityKey}@{version}` 区分实例和能力版本 |
| `binding` | 摘要覆盖账户、引用、资源及绑定修订、契约、策略、驱动、凭据引用、操作映射和执行端等信息 |
| `publicationRevision` | 标识一次网关授权的修订。更新发布或停用时递增 |

`GET /capabilities/search` 用于发现候选。用户通过 `POST /capabilities/publications` 提交引用、绑定摘要、当前发布修订和启用标记。启用时指定 1 至 10000 的额度，网关校验目标并设置剩余额度。`GET /resources/{id}/capabilities` 只返回该实例当前获准且仍有额度的操作。

例如，将某个实例的访问地址迁到另一台服务器后，资源 ID 和能力版本可以保持不变。访问绑定更新会改变摘要，旧发布不再匹配。用户需要按新摘要发布，原来等待确认的调用不能随之转向新地址。

## 6. 调用、审批与回执

### 6.1 三种资源调用入口

| 入口 | 目标选择与校验 |
| --- | --- |
| HTTP | `POST /invocations` 提交调用编号、资源 ID、带版本的能力键和输入。服务端解析当前可用绑定 |
| 会话工具 | `ResourceTools` 搜索获准操作，为候选生成 `ai-` 开头的调用编号。会话端保存摘要和发布修订，提交时核对模型返回的编号、实例和能力，再由任务端复核版本 |
| 持久任务与工作流 | 提案或计划引用具体候选，执行时通过网关预检和派发。工作流的 `CALL` 节点可以直接引用资源能力 |

例如，假设资源 `42` 已发布只读能力 `test.air@1`，客户端向 `POST /invocations` 提交以下请求。

```json
{
  "invocationId": "air-reading-001",
  "resourceId": "42",
  "capability": "test.air@1",
  "input": {}
}
```

HTTP 请求只接受以上四个字段。`resourceId` 使用数字字符串，`input` 使用对象。普通客户端不能使用会话工具保留的 `ai-` 前缀。

### 6.2 从提交到执行

1. **登记**。服务按账户和 `resource/{invocationId}` 查找已有调用。同一编号、引用和输入返回已有回执。复用编号却更换目标或输入会产生冲突。新调用在 `gateway_call` 中记录目标和发布修订。
2. **确认**。资源调用入口自动确认低、中风险只读操作。写操作或高风险读取返回 `WAITING_USER`。用户以 `callId` 查询 `GET /capabilities/calls/{callId}`，再向 `POST /capabilities/calls/{callId}/decision` 提交原始 `digest` 和布尔值 `approved`。拒绝或过期的调用不派发。
3. **派发**。网关重新校验目标和发布授权，扣减额度，进入 `DISPATCHING`。驱动按已记录的资源修订读取配置。发送时检查资源仍处于启用状态、调用未取消、授权与执行期限仍有效。
4. **回执**。`GET /invocations/{invocationId}` 返回调用编号、网关调用 ID 和状态，并按实际结果附带资源 ID、追踪 ID、输出、错误码和耗时。用户可通过 `POST /capabilities/calls/{callId}/cancel` 请求取消并读取实际状态。

### 6.3 不确定结果

明确成功和失败分别记录为 `SUCCEEDED` 和 `FAILED`。写操作发出后，如果网关无法确认远端是否已经生效，例如业务回执丢失，则记录 `UNKNOWN_EFFECT`。查询或重复提交相同调用编号只读取已有记录，不会再次发送该写操作。取消请求也不能证明远端已撤销外部变更。

## 7. 实现与验证依据

- [数据库迁移清单](../src/main/resources/db/changelog/db.changelog-master.yaml) 中的 004、005、006 分别记录资源与绑定、探测结果和网关资源调用字段。
- [资源服务](../src/main/java/cc/guyimaple/project/babata/capability/service/impl/resource/) 负责登记、候选、探测和执行快照。[直连驱动](../src/main/java/cc/guyimaple/project/babata/capability/driver/resource/) 负责目标解析及 HTTP、MCP 交互。
- [任务服务实现](../src/main/java/cc/guyimaple/project/babata/task/service/impl/) 中的 `ResourceInvocationsImpl` 处理调用编号和重放，`CapabilityGatewayImpl` 管理发布、决定、派发及回执。
- [集成测试](../src/test/java/cc/guyimaple/project/application/SecurityIntegrationTest.java) 中的 `resourceRegistryLifecycle`、`directHttpResource`、`directMcpResource` 覆盖登记和协议执行。`m3HttpReplay`、`m3Callbacks`、`m3Approval`、`m3Task`、`m3LocalToolApproval` 和 `m3Cancel` 覆盖重放、会话工具、审批、持久任务、会话工具授权和取消。
