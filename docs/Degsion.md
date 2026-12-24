# Babata 个人智能助手平台架构设计

- 版本：v1.2（主 Agent 自主编排与持久任务）
- 日期：2026-12-24
- 基线：当前工作区，已实施至迁移 028（主助手绑定和委派回执）。实现和验收分别记录在[开发计划](../tasks.md)和[版本矩阵](version-matrix.md)。

本文描述目标架构。§1.1 列出实现边界，§18 列出后续交付顺序。协议、伪代码、数据表和接口为设计契约，实际入口与运行方式见对应模块及 [README](../README.md)。

## 1. 产品定位与范围

### 1.1 目标

用户把工作交给一个主 Agent **Babata**。Babata 理解目标、补齐必要条件、发现账户可用能力，自动编排执行步骤并创建带触发条件的任务。用户可以离开对话，之后在其他会话中查询进度、调整要求、暂停或结束任务，核对交付物和操作记录。日常使用无需选择专业 Agent 或绘制流程图。

优先验证两类委派。一次工程修改交给指定电脑上的 Codex，验证设备绑定、专业委派和交付验收。定期筛选重庆后端岗位并按授权跟进 HR 回复，验证多次触发、跨轮记忆和外部沟通边界。会议与创作继续作为可组合能力。

|当前入口|已具备的基础|待补齐|
|---|---|---|
|conversation 会话与消息流|按账户绑定 Babata，保留显式选择，支持跨会话修改和查看修订差异|场景化引导|
|B1–B2 任务规划|按账户检索候选，经 SDK 预检，确认后提交单步任务或固定文本图|多文件工程和真实招聘接口授权|
|ManualTaskServiceImpl|手动、Cron、事件触发，任务修订和运行快照|接入实际业务事件源|
|PlanServiceImpl、PlanCompiler、FlowGram|创建流程时关联 Task，可发布版本、启动图、查看运行树；支持自动编译固定文本流程并复用同一 Task|扩展动态规划验收|
|设备与 Agent 连接器|设备启停、本地 ACP 工具绑定和文本交互，详见 §10.6|跨物理主机验证与多文件工程|
|场景验证|P3 合成招聘站，P4 隔离会议回归，P5 受控 Planner 与创作演示|真实招聘接入、Android 真机全程、真实规划模型与创作推理分别验收|

### 1.2 核心用例

|编号|用例|核心能力|验收结果|
|---|---|---|---|
|UC-01|会议助手|手机录音、上传、ASR、摘要、飞书集成|真实录音转写为可编辑纪要，上传到指定文档位置|
|UC-02|求职助手|岗位检索、浏览器交互、简历匹配、持续沟通|候选岗位列表、去重、授权范围内投递与真实回复记录|
|UC-03|3D 手办助手|多视角生成、重建、Blender 处理、质量检查|GLB/OBJ 等模型、纹理、尺寸与网格检查报告|
|UC-04|图片与视频创作|模型调用、异步生成、审核、FFmpeg 合成|可下载图片、视频与生成参数|
|UC-05|通用办公|文件、外部应用、知识检索、审批|可执行、可查询、可恢复的个人任务|
|UC-06|高级编排|动态 Agent 定义、工作流画布、调试|不用重新部署服务即可发布新 Agent/流程|
|UC-07|工程委派|按项目定位设备与本地 ACP Agent|指定工作区内的差异、测试结果和未完成事项可核对|
|UC-08|对话管理任务|澄清、创建、查询、修订、暂停、恢复、结束|跨会话定位原任务，可追溯历史要求|

### 1.3 范围约束

- 第一阶段以单用户自托管、少量设备为目标；所有核心记录提前保留 owner_id，为未来多用户扩展预留隔离边界。
- 不开发通用基础大模型、ASR/视频/3D 模型；接入现有服务或本地推理能力。
- 不建设手机系统级常驻监听、未经授权的录音、隐蔽控制或任意远程命令执行。
- 不绕过网站验证码、反自动化控制或访问限制；缺乏合规接口或授权时提供草稿、导入或人工接管模式。
- 不承诺第三方网站永久兼容、后台手机录音无限制运行或 AI 输出始终正确。
- 初版集中管理 Agent 和任务，不引入独立微服务集群，除设备客户端及外部推理/工具服务外。

## 2. 总体架构

### 2.1 系统上下文

```mermaid
flowchart TB
  U[用户]
  WEB[Web Studio]
  PHONE[Android Client]
  PC[Desktop Worker / Browser Extension]
  U --> WEB
  U --> PHONE
  WEB --> API
  PHONE --> DG
  PC --> DG
  subgraph S[Assistant Server]
    API[REST API / SSE]
    DG[Device Gateway]
    PA[Babata 主 Agent]
    TE[Task Engine]
    OR[Orchestration]
    RT[Spring AI Agent Runtime]
    CG[Capability Gateway]
    MEM[Memory and Artifact]
    SEC[Policy and Audit]
    API --> PA
    API -->|任务查询与控制| TE
    PA -->|主 Agent 推理| RT
    PA -->|发现候选| CAT[账户能力目录]
    PA -->|结构化提案| VAL[任务服务校验与授权]
    VAL -->|绑定版本与触发器| TE
    TR[手动 / 定时 / 事件] --> TE
    TE -->|运行快照| OR
    OR --> CG
    CG --> AC[Agent 连接器]
    TE -->|状态与成果事件| PA
    AC -->|内置| RT
    AC -->|本地 ACP| DC[设备连接器]
    DC --> DG
    RT --> CG
    TE --> MEM
    RT --> MEM
    VAL --> SEC
    CG --> SEC
    CG --> DC
  end
  CG --> MCP[MCP / Native APIs]
  CG --> A2A[External Agents]
  CG --> AI[ComfyUI / Tripo / ASR / FFmpeg]
  RT --> MC[模型连接器] --> LLM[Model Providers]
  PC -->|本机 ACP| LOCAL[本地 Agent 工具]
  TE --> DB[(PostgreSQL)]
  MEM --> DB
  MEM --> OBJ[(S3 / MinIO)]
```

### 2.2 分层职责

|层|模块|职责|禁止依赖/行为|
|---|---|---|---|
|交互层|Web / App / IM Adapter|消息、任务、审批、资产、设备、编辑器|不能直接调用模型供应商密钥|
|助手层|conversation|意图理解、澄清、创建任务、汇报|不能绕过任务授权直接执行危险操作|
|任务层|task|调度、持久化、触发、租约、重试、取消、恢复|不保存完整文件或原始音视频|
|编排层|task 内编排包|固定图、主管委派、Planner、Team|不直接访问设备通道|
|Agent 层|agent|Agent 工厂、版本解析、运行、状态与事件适配|不暴露框架内部对象给外部 API|
|能力层|capability|工具目录、动态发现、调用、结果归一化|所有副作用必须受策略检查|
|设备层|task 内设备包|配对、心跳、远程命令、状态回报|设备不得声明即获得权限|
|数据层|memory / artifact|个人记忆、产物元数据及对象存储|不把未经验证的网页内容提升为系统指令|
|横切层|security / event / observability|认证鉴权、审计、事件、指标、追踪|不输出明文凭据|

### 2.3 架构决策记录（ADR）

|编号|决策|原因与权衡|
|---|---|---|
|ADR-001|Spring AI Agent 作为可替换内核|复用类型化 Agent、Graph、工具委派；孵化 API 需要隔离|
|ADR-002|Task Engine 独立于 Agent Runtime|等待天级事件不应占用模型会话或线程|
|ADR-003|MVP 模块化单体 + PostgreSQL|部署简单；事务、任务状态、Outbox 边界明确|
|ADR-004|设备主动连接中心|无需开放个人电脑入站端口；需处理断线、租约和重连|
|ADR-005|DSL 与运行时分离|保证网页定义可版本化及跨框架迁移|
|ADR-006|默认人工确认外部副作用|降低误投、误发、误删风险；后续按任务授予有限权限|
|ADR-007|产物使用对象存储引用|避免在消息、数据库及模型上下文中复制大二进制文件|
|ADR-008|事件至少一次，操作幂等|分布式执行不宣称 exactly-once；不确定副作用需对账|
|ADR-009|初期不引入 NATS、Redis 锁或 Temporal 作为必要依赖|数据库可满足初期吞吐；保留演进接口|
|ADR-010|业务 Agent 以配置/Skill/Provider 实现|不将会议、求职、创作逻辑写死到中心助手|
|ADR-011|调试和会话运行保留 UUID，持久任务运行使用正 Long 的十进制字符串|兼容已有客户端。取消入口按规范格式分流，两条路径均按认证账户隔离，详见[运行控制契约](run-control.openapi.yaml)|
|ADR-012|手动触发按账户与任务锁定任务行，先重放再检查重入，事务内写入运行、步骤和初始检查点|同任务启动串行化，数据库唯一键兜底。等待、执行及外部调用均不占用启动事务|
|ADR-013|数据库时钟决定租约有效性，领取时递增 fence_token，提交后使用独立后台身份解析 Agent 并复验授权|多实例跳过锁行，过期提交被拒绝。令牌只隔离数据库结果，不能阻止已经发出的外部调用|
|ADR-014|平台检查点关联逻辑步骤与尝试，框架检查点保存已完成的工具轮次和调用序号|应用重启可恢复已确认轮次。部分文本只作进度展示，未知副作用暂停对账|
|ADR-015|短事务内锁定调度门记录后按有效租约检查容量，每轮模型调用单独预留和结算|低并发 MVP 优先保证跨实例配额一致性。未报告用量保留预留，重试沿用剩余额度|
|ADR-016|Liquibase 012 为任务、运行、步骤、尝试和订阅变更同事务写入 Outbox，运行事件用独立的递增序号回放|本地消费者以消费者名和消息主键去重，先到信号保留在 Inbox。仅清理已投递的连续历史前缀，游标失效时读取运行快照|
|ADR-017|单步任务将审批或事件作为执行前置条件。模拟写入按运行预留一次调用，目标和正文绑定审批，审批有效期截至运行截止时间|写权限不会暴露为通用工具。模拟回执与扣额同事务保存，未知结果只查询回执。后续接入远程提供方时需单独处理跨系统提交边界|
|ADR-018|定时器使用 IANA 时区和六字段 Cron，按触发器、任务顺序加锁|正常轮询容差五秒，默认跳过漏触发和重入。定时器与手动启动共用计划快照与幂等检查|
|ADR-019|Workflow 和 Team 共用草稿与只追加版本，启动时冻结拓扑、成员、输入映射与模型参数|编译时只接受白名单节点、字符串路径、成对分叉与汇合。等待期间修改定义不会改变已审批参数。P2 只支持单个末尾发布动作|
|ADR-020|同一运行下每个逻辑节点独立保存步骤与依赖，行锁串行推进，Agent 按节点隔离上下文和租约|并行分支共享预算，单支重试保留其他结果。未选路径标记 NOT_SELECTED，JOIN 按前驱名聚合一次。取消向所有未完成成员传播|
|ADR-021|Supervisor 按发布顺序对关键词命中的候选取前 K 个，禁止递归。团队与模拟转写通过版本授权和调用日志接入能力网关|受权集合由用户授权、策略白名单和 Agent 已发布引用共同约束。团队入口只接收 text，返回运行号供异步跟踪|
|ADR-022|任务中心按账户读取任务运行历史，浏览器只在当前标签页按登录主体保留导航标识和 SSE 序号|重连携带 Last-Event-ID，服务端状态与步骤快照为准。展示真实用量、等待原因和部分结果。审批确认使用服务端摘要与版本，正文只读|
|ADR-023|图运行可配置共享 Token 预算。已出现失败节点的运行禁止领取新步骤，推进器取消尚未执行的兄弟分支|已完成的分支结果可查，执行中的租约完成结算后再结束运行。模型调用前继续使用原子预留保护总额度|
|ADR-024|单实例 Device Gateway 共用 P2 运行、等待、Outbox、Inbox 与审批。命令以设备连接代次隔离，每次仅一条浏览器操作|设备认证独立，声明不自动授权。重连复用命令号，读取可重放，写入只按原业务键对账|
|ADR-025|P3 仅开放本机合成招聘站的固定操作，Go 使用系统凭据库和落盘日志，通过子进程管道调用 Playwright|站点响应在独立浏览器上下文内生成，禁用外网请求。按任务和会话限制重入，修改草稿须重新审批，保留历史回执|
|ADR-026|按类别定义连接器接口，实例通过有类型的引用组合|模型推理、设备通信和 Agent 运行有不同的输入、生命周期及权限。调用方只依赖所需类别的契约|

### 2.4 连接器

连接器是各类接入方式的统称。**类别**决定业务接口，**实现**负责适配具体系统或协议，**实例**是用户保存的一份可独立选择、授权和停用的配置。例如同一种模型实现可以配置多个实例，每个实例对应一个服务地址、凭据和模型标识的组合。

|类别与接口|调用方可用的操作|实现及实例目标|
|---|---|---|
|模型 `ModelConnector`|查询模型能力、推理、流式推理、取消，返回内容、工具请求、用量和结束原因|如 OpenAI 兼容实现，指向一个指定模型|
|设备 `DeviceConnector`|查询在线状态与能力、投递命令、接收事件和回执、请求取消|如 Device Hub 实现，绑定一台已配对设备|
|Agent `AgentConnector`|启动运行、订阅事件、取消、按能力恢复，返回运行句柄及最终结果|内置实现引用发布版本，本地 ACP 实现引用设备连接器和本机工具|

各类别分别提供实例列表、配置校验和解析服务。只共享标识、归属、名称、实现标识、配置版本、启停状态等管理约定。没有跨类别的通用调用接口。新增类别时定义自己的接口、配置结构和实现注册方式。新增同类实现只需适配该类别契约并声明支持的能力。

实例之间按需引用。一个设备可以供多个本地 Agent 使用，也可以独立执行浏览器任务。删除上层实例不会级联删除设备或模型。保存和发布时按账户检查目标类别、实现能力和引用环，存在有效引用时拒绝删除。运行开始时固定所选实例及其依赖的配置版本，调用前逐层复核当前授权、启停和可用性。停用或撤权立即阻止新调用，禁止自动换用其他目标。运行时限制嵌套深度并检测递归调用。

## 3. 技术栈和兼容性

|领域|建议|
|---|---|
|语言|Java 21 LTS；锁定支持该 JDK 的框架版本，虚拟线程用于适合阻塞 I/O 的任务|
|框架|Spring Boot 与 Spring AI 2.1 相容版本；Spring AI Agent 官方实验仓库对应版本|
|持久化|PostgreSQL、Spring Data JPA + JDBC（调度关键 SQL）、Liquibase|
|HTTP|Spring MVC REST、SSE；设备端 WebSocket；外部服务 HTTP/gRPC|
|对象存储|S3 接口，MinIO 或云对象存储|
|前端|React + TypeScript + Ant Design；工作流编辑器 FlowGram.ai；状态缓存 TanStack Query|
|桌面|Go Worker；浏览器 Chrome Extension 或 Playwright/CDP（独立浏览器 profile）；必要时 macOS Accessibility/Windows UI Automation|
|手机|Android Kotlin 原生，前台录音服务、Room 或本地队列|
|认证|Spring Security + OIDC；可使用 Keycloak；设备使用独立凭据|
|观测|OpenTelemetry SDK/Collector、Tempo、Loki、Grafana|
|演进|Redis（缓存/限流）、NATS JetStream（跨实例事件）、Temporal（复杂持久化流程）按需要选择|
|部署|本地 Docker Compose 优先，Kubernetes 用于正式部署和推理服务|

P0 已建立[版本矩阵](version-matrix.md)，升级时需核对 Maven BOM、依赖、Node/PNPM 和设备 SDK，并验证以下 API：ChatClientAgent、ModelGraphAgent、GraphAgent、AgentNodes.subAgent、AgentTools.asToolCallback、运行事件及 Checkpoint。不能假设这些类在任意历史 Spring AI 版本中存在。若实验 API 暂不可用，可在 adapter 层使用稳定 ChatClient 实现单 Agent，核心模型和任务契约不变。

## 4. 领域模型

### 4.1 概念和一致性边界

|对象|含义|不可混淆的概念|
|---|---|---|
|Connector Instance / Revision|指定类别和实现的一份配置及只追加版本，按类型引用其他实例|独立于在线连接和单次运行|
|AgentDefinition / Version|内置 Agent 的角色、模型连接器引用、工具、指令、输入输出模式|不是一次运行|
|AgentTeam / Version|成员、协作策略、边界、资源预算|对外可作为一个能力|
|Workflow / Version|静态流程 DSL 与能力引用|不是运行轨迹|
|Task|用户授予的长期工作目标|可产生多个 Run|
|Run|某次触发产生的执行实例|重复触发须去重|
|Step / Attempt|执行单元及一次尝试|重试产生新 Attempt|
|Session|对话历史和交互上下文|不是 Task 或 Checkpoint|
|Capability|已注册的可调用能力及 Schema|声明不等于授权|
|Invocation|一次具体能力执行及副作用凭据|用于对账、幂等、审计|
|Device|已配对的执行节点|前端在线状态不代表可执行|
|Artifact|不可变或版本化的交付物引用|不等于聊天消息附件内容|
|Memory|带来源、权限与作用域的记忆记录|不等于全量历史对话|

```mermaid
erDiagram
  OWNER ||--o{ TASK : owns
  OWNER ||--o{ DEVICE : pairs
  OWNER ||--o{ SESSION : starts
  AGENT_DEFINITION ||--o{ AGENT_VERSION : versions
  TEAM_DEFINITION ||--o{ TEAM_VERSION : versions
  WORKFLOW_DEFINITION ||--o{ WORKFLOW_VERSION : versions
  TASK ||--o{ RUN : triggers
  RUN ||--o{ STEP : contains
  STEP ||--o{ ATTEMPT : retries
  RUN ||--o{ INVOCATION : performs
  RUN ||--o{ ARTIFACT : produces
  RUN ||--o{ APPROVAL : requests
  RUN ||--o{ CHECKPOINT : persists
  DEVICE ||--o{ DEVICE_COMMAND : executes
  CAPABILITY ||--o{ INVOCATION : resolves
```

### 4.2 标识和版本

- 实体主键统一使用 SuperEntity 的 Long id，API 采用十进制字符串；时间以 UTC 保存，显示用户时区。
- Agent/Team/Workflow 已发布版本不可修改，新编辑产生草稿并发布新版本。
- Run 开始时记录完整配置版本集合及模型策略快照；恢复时不得隐式切换新版本。
- capability_id 为稳定命名空间（如 device.audio.record.start），version 为兼容性版本。
- task_id、run_id、step_id、invocation_id、trace_id 分开使用，禁止用 conversationId 替代。
- 多用户查询必须同时带 owner_id；对象存储路径采用 owner 受控前缀；owner 从认证上下文获取，不信任请求体。

## 5. Maven 模块与依赖边界

以根 POM 和架构测试为准。新增主助手能力沿用现有业务边界。

|归属|职责|
|---|---|
|conversation|管理会话、澄清轮次、来源消息与任务引用，调用主 Agent，展示任务回执|
|task|管理提案、任务修订、编排发布、触发、运行、审批、设备执行及结果。设备回执和步骤推进保留同一事务边界|
|agent、model、capability、security|复用 Agent 运行与注册、模型适配、能力检索与分发、授权检查|
|domain、api、common、application|共享契约、HTTP 通用处理、持久化与迁移、组合装配。Web 与各 Worker 保留现有入口|

目标调用链为 conversation → task 提供的 SDK Starter → task 服务。结果通过事件回传，断线后按任务 ID 重查。task-sdk-starter 只暴露命令和查询契约，不传递 JPA 实体。两个业务模块保持可独立运行，禁止直接依赖对方实现或访问对方仓库。主 Agent 的工具由调用侧装配，功能模块不反向依赖业务模块。

### 5.1 连接器在现有模块中的归属

`domain` 放置各类别契约和引用类型。`model` 管理模型实例及协议适配，`agent` 管理 Agent 实例并实现内置和本地 ACP 两种适配器。设备连接器由现有 `task` 的设备子包实现，保留命令与任务回执的一致性边界。桌面 Worker 负责本机 ACP 通信。

组合部署由 `application` 装配接口。独立部署时，会话进程通过设备服务客户端实现设备契约，命令路由到持有设备连接的网关。`agent` 不直接依赖 `task`，无需在会话进程复制设备连接状态。

## 6. Agent Runtime

### 6.1 定义

```json
{
  "id": "meeting-agent",
  "version": 1,
  "name": "会议纪要助手",
  "kind": "CHAT_CLIENT",
  "description": "从指定转写文本生成结构化会议纪要",
  "modelConnectorId": "102",
  "instructions": "根据会议转写提取决议；不明确信息标为待确认",
  "skillRefs": ["meeting-notes@1"],
  "capabilityRefs": ["artifact.read.text@1"],
  "inputSchema": {"type":"object","required":["transcriptId"],"properties":{"transcriptId":{"type":"string"}}},
  "outputSchema": {"type":"object","required":["summary","actions"],"properties":{"summary":{"type":"string"},"actions":{"type":"array","items":{"type":"object"}}}},
  "memoryScope": "TASK",
  "policy": {"maxModelCalls":12,"maxToolCalls":20,"timeoutSeconds":180,"maxOutputTokens":4000}
}
```

用户在连接器中心选择模型实现，一次提交以下配置即可创建可调用的模型实例。示例中的 `modelKey` 是上游模型名，`apiKey` 是只写凭据。

```json
{
  "implementation": "openai-compatible",
  "name": "通用文本",
  "baseUrl": "https://api.openai.com/v1",
  "apiKey": "<仅创建或轮换时提交>",
  "modelKey": "example-model"
}
```

服务端校验地址白名单，将密钥交给 SecretStore，配置中只存密钥引用。更换地址须重新提供凭据。超时、并发、温度、输出上限、费率和额度可选。列表、日志、版本快照及运行事件均不返回密钥。

Agent Studio 和运行服务直接查询当前主体可用的模型提供器列表，每项对应一个已授权且启用的模型连接器实例，包含 id、名称、modelKey、版本和能力。按工具调用、结构化输出或多模态需求过滤。草稿保存所选 id，发布时固定配置版本。运行时按引用解析 ModelConnector，统一传入消息、工具声明、参数和运行上下文，由实现处理鉴权、协议转换及错误映射。每轮调用沿用预算预留和用量结算。结构化输出须通过 Schema 校验，失败时有限重试。

### 6.2 内置 Agent 的框架适配契约（平台自定义）

会话、任务步骤和 Team 成员统一选择 `agentConnectorId`，通过 AgentConnector 获取运行事件和结果。内置实现将固定的 AgentVersionRef 交给下列 AgentRuntime。本地实现见 10.6，直接使用设备通道，无需创建内置 Agent 定义或指定云端模型。两者都将进度、增量、完成、失败和取消映射为平台运行事件。不支持恢复时明确返回能力不支持，禁止静默重启。

```java
public interface AgentRuntime {
    AgentHandle resolve(AgentVersionRef version);
    RunHandle start(AgentHandle agent, AgentInput input, RunContext context);
    RunHandle resume(AgentHandle agent, RunIdentificationRef identification,
                     ResumeInput input, RunContext context);
    void cancel(RunHandle handle);
}

public interface AgentFactory {
    boolean supports(AgentKind kind);
    AgentHandle build(ResolvedAgentDefinition definition);
}

public record RunContext(
    Long ownerId, Long taskId, Long runId, Long stepId,
    String policySnapshotId, String traceId,
    Instant deadline, String idempotencyKey) {}
```

- AgentHandle 是平台不透明包装，内部持有 Spring AI Agent 对象，禁止序列化。
- ChatClientAgent 工厂注入基于 ModelConnector 的模型适配器、指令、工具回调以及事件监听。
- GraphAgent 适配器把发布的 DSL 编译为图；ModelGraphAgent 用于需要显式模型循环的节点。
- 通过 adapter 把框架流式事件转换为平台事件（delta、tool start/result、node start/result、waiting、terminal）。
- 运行权限、总 Token 预算和截止时间从外层上下文下传，嵌套 Agent 不能重置限制。
- CheckpointFeature/SessionFeature 根据锁定版本实现；生产持久化适配需做重启恢复验证。不能使用内存 Checkpoint 承诺持久化。
- 缓存已编译的版本，不缓存跨用户可变上下文。模型单例是否线程安全需验证，任务数据不得放入共享 mutable bean。
- 流式文本是预览，只有终态经输出校验的结果可写入正式产物。

### 6.3 上下文隔离

上下文构建顺序：平台规则 → Agent 版本指令 → 选择的 Skill → 当前任务输入 → 经授权检索的记忆及产物摘要 → 当前执行历史。网页、邮件、文档、HR 消息等均标记为外部不可信数据，而非平台指令。

子 Agent 默认只接收任务相关输入，独立的会话和工具权限；必要共享消息通过显式输入映射。对历史消息按预算压缩，保留原文引用及重要约束。LLM 不能直接获得凭据、内部连接信息或权限令牌。

## 7. Babata 主 Agent 与流程编排

**B1 实施边界**　主助手使用选定内置版本的模型修订和平台规划指令。服务端提供最多 20 个可用的内置候选，模型只能建议答复、澄清、近期查询或单步提案。会话服务从已持久化的用户消息取得来源，执行引用必须命中本轮候选。保存提案不启动任务，用户确认后再核对执行器与模型。标准显式对话保留原有工具能力。见 [ADR 011](version-matrix.md#adr-011-babata-一次性文本委派)。

**从对话到任务的目标协议**

1. **识别意图**。默认会话绑定账户配置的 Babata 发布版本。普通问答直接回复，查询走只读工具。委派工作时提取目标、交付标准、触发与停止条件。更新任务优先用会话中的任务引用，跨会话有多个候选时先澄清。
2. **发现能力**。按 §9.1 查询可见候选，区分缺少配置、暂时离线和需要授权。只追问会改变结果或权限的缺项。无法执行时展示缺口和可行替代方案。
3. **生成提案**。简单委派复用单步任务；重复流程编译成固定 Workflow；依赖中间结果的局部决策才使用 §7.3 的运行内 Planner。定时触发复用已发布计划，无需每次重新规划。
4. **校验与提交**。服务端解析引用，校验输入输出、无环依赖、预算、时区、授权范围和交付条件。有明确委派且授权充分时自动提交；越出已有范围时展示目标、频率、外部影响和待授权项。模型无权自行批准。批准计划不等于批准所有外部操作。
5. **执行与反馈**。任务引擎接管触发、等待和恢复。只有提交成功后才返回任务卡、下一次触发或首个运行号。Babata 根据持久化结果汇报完成、部分完成、失败或待处理，附证据链接。结果未知时先对账。

|提案字段组（目标契约）|内容与可信来源|
|---|---|
|来源与修订|服务端绑定账户、会话、消息、提案 ID、修订号；修改时携带目标 Task 和预期版本|
|用户意图|原始消息引用、目标、结构化约束、已确认偏好、验收标准、停止条件|
|触发与执行|立即一次、手动、Cron 或事件；每个触发器映射入口和输入。单步执行器或流程节点、依赖、参数映射、交付物|
|能力与策略|候选引用、所需权限、预算、超时、失败策略。服务端解析并冻结实际版本，授权来自有效 Grant|

主 Agent 只获受限的能力查询、提案校验与提交、任务查询与变更、成果查询和请求审批工具。工具调用与工作台操作共享服务端校验。专业 Agent 只继承当前步骤所需权限，默认不继承创建任务或扩大授权的工具。

### 7.1 策略

|模式|实现|应用|阶段|
|---|---|---|---|
|Workflow|GraphAgent / 平台 DSL|会议纪要、媒体生成|P2|
|Supervisor|AgentTools.asToolCallback / 受控委派|任务选择、专业 Agent 调用|P2|
|Planner-Executor|结构化计划 + Task Engine DAG|多步骤内容生成、复杂办公|P5|
|Hierarchical|Team 作为能力，可递归组合|跨领域复杂任务|P5|
|Group Chat|共享讨论空间 + Speaker Selector|设计评审、多角度分析|后期|
|Blackboard|事件驱动共享任务池|分布式自主协作|后期|

Supervisor 不直接获得整个能力目录，而从授权的目录中检索 Top-K 专业能力，执行工具网关再次验证。对子 Agent 调用限制总深度、次数、并行度。禁止循环委派；仅 Workflow 中经过校验的显式有界循环可执行。

### 7.2 Workflow DSL

```json
{
  "schemaVersion": 1,
  "id": "meeting-notes",
  "version": 1,
  "entry": "transcribe",
  "nodes": [
    {"id":"transcribe","type":"TOOL","ref":"asr.transcribe@1","input":{"audioId":"${input.audioId}"}},
    {"id":"summarize","type":"AGENT","ref":"agent-connector:401@1","input":{"transcriptId":"${steps.transcribe.output.artifactId}"}},
    {"id":"approve","type":"APPROVAL","input":{"draft":"${steps.summarize.output}"}},
    {"id":"publish","type":"TOOL","ref":"feishu.doc.publish@1","input":{"draft":"${steps.summarize.output}"}}
  ],
  "edges":[{"from":"transcribe","to":"summarize"},{"from":"summarize","to":"approve"},{"from":"approve","to":"publish","when":"approved"}],
  "policy":{"maxSteps":20,"timeoutSeconds":3600}
}
```

AGENT 节点的 ref 指向 Agent 连接器实例及配置版本，示例中为实例 401 的第 1 版。上述示例从已经上传的录音开始；录音本身由 Device Hub 与 Task Engine 管理。

节点类型：START/END（可通过 entry/终点隐式表达）、AGENT、TOOL、CONDITION、PARALLEL、JOIN、LOOP（必须限制迭代）、APPROVAL、WAIT_EVENT、SUBFLOW、TRANSFORM。MVP 先实现 AGENT/TOOL/CONDITION/PARALLEL/JOIN/APPROVAL；WAIT_EVENT 交给任务引擎持久化执行。

编译步骤：解析 schemaVersion → 解析已发布能力版本 → 检查节点、入口、可达性、非结构化循环、分支合并 → 校验输入引用和 JSON Schema → 校验资源/权限 → 生成执行计划 → 构造 GraphAgent 或平台任务节点。

使用统一 NodeData/JsonNode 作为动态边界，内部 Agent 可用强类型 record；工作流表达式只能读取允许的变量路径、比较及有限运算，不执行任意 JavaScript/SpEL/SQL。并行输出定义明确命名空间；禁止多个分支无规则覆盖同一字段。区分 Spring AI 图节点内同步并行与任务引擎的可持久化独立 Step 并行。需要长时间等待、单分支恢复或外部副作用时优先后者。

### 7.3 Planner-Executor

Planner 生成以下受约束数据：task objective、stepId、capability/agentConnectorRef、输入、dependsOn、交付物、预算、timeout。Scheduler 校验版本、授权、依赖无环及预算才允许启动。Evaluator 输出 PASS / REPLAN / USER_INPUT / FAIL 与原因；重新规划增加 plan_version，不变更已完成步骤或历史产物。限制重新规划次数（初始建议 3 次）。

### 7.4 Team SPI

```java
public interface OrchestrationProvider {
    String strategy();
    ValidationResult validate(TeamVersion definition);
    ExecutionPlan compile(TeamVersion definition, InvocationContext context);
}
```

Team 对外统一为可调用 Capability，内部策略可生成 GraphAgent 或持久化执行计划。对长任务返回 accepted/runId，而不是阻塞等待结果。所有可见运行步骤产生标准事件。

## 8. Task Engine：持久化任务核心

### 8.1 三层任务模型

Task 定义长期目标和触发策略（例如每日 09:00 搜索岗位）；Run 为单次触发；Step 是本轮执行的可调度单元。持续任务在 ACTIVE 状态等待后续触发，单次 Run 正常结束，不允许用一条永不结束的 Agent 线程模拟持续任务。

Task 状态：DRAFT、ACTIVE、PAUSED、COMPLETED、CANCELLED、ARCHIVED。
Run/Step 状态：QUEUED、RUNNING、WAITING_EVENT、WAITING_USER、RETRY_WAIT、CANCEL_REQUESTED、SUCCEEDED、FAILED、CANCELLED。状态变更必须校验来源状态和 optimistic version。Run 状态由外层调度协调，不依赖前端连接是否存在。

```mermaid
stateDiagram-v2
    [*] --> QUEUED
    QUEUED --> RUNNING: claim
    RUNNING --> WAITING_EVENT: durable wait
    RUNNING --> WAITING_USER: approval/input
    WAITING_EVENT --> QUEUED: matching event
    WAITING_USER --> QUEUED: approved or answered
    WAITING_USER --> CANCELLED: denied/cancelled
    RUNNING --> RETRY_WAIT: retryable failure
    RETRY_WAIT --> QUEUED: due
    RUNNING --> SUCCEEDED
    RUNNING --> FAILED: terminal failure
    RUNNING --> CANCEL_REQUESTED
    CANCEL_REQUESTED --> CANCELLED: acknowledged
    QUEUED --> CANCELLED
    WAITING_EVENT --> CANCELLED
    WAITING_EVENT --> FAILED: timeout
    SUCCEEDED --> [*]
    FAILED --> [*]
    CANCELLED --> [*]
```

**提案、任务与运行的一致性（单步立即执行与持续文本图已实施）**

- 草稿提案独立保存，澄清、预览、校验失败均不注册触发器。提交按账户、提案 ID 和修订去重，同键不同内容报冲突。任务服务在同一事务内完成版本绑定、触发器、提交回执和 Outbox 写入。提交响应丢失可重取原任务。
- 单步走已有执行器；图任务复用流程定义关联的 Task，抽取现有创建逻辑，避免同时调用创建流程和创建普通任务产生两条记录。立即执行只触发一次；定时任务默认等待首个到期点。手动、定时和外部事件均按绑定版本启动，保持旧入口兼容。
- 任务修订保存目标、流程版本、触发策略、约束和授权引用。使用乐观锁更新，冲突时重读并展示差异。新版本只影响后续 Run，历史记录和运行中快照不改写。涉及执行目标或权限变化时重新校验，旧审批不能用于新参数。撤权立即阻止后续调用。
- 暂停阻止新触发，恢复按漏触发策略处理；取消当前 Run 与终止整个 Task 分开。终止时关闭所有触发器并请求取消在途执行，保留已发生的外部结果。运行内重规划不得重写长期任务定义或扩大权限。

### 8.2 调度与并发

- PostgreSQL 为任务状态权威。Scheduler 扫描到期触发器与 ready steps，支持多实例通过 FOR UPDATE SKIP LOCKED 领取。
- 领取事务仅更新状态、lease_owner、lease_until、fence_token（单调递增）、attempt_no，提交后再执行外部调用。
- Worker 按固定周期续租，续租与结果提交均比较 fence_token；旧 Worker 结果不能覆盖新的状态。
- 设备/工具支持递增 fencing 时下传，否则不能假设 fencing 能阻止旧进程已经造成的副作用。
- 任务耗时超出租约时，恢复器判断执行是否可重试。读取型调用可重试，非幂等外部动作进入待对账状态（WAITING_EVENT，reason=RECONCILE）。
- 全局、每用户、每模型、每设备、每任务并发限制在调度层执行，模型预算在能力调用前原子保留并于结果后结算。
- 取消采用协作式中断并传播到子任务/外部服务；已经发生的外部副作用不得标记为撤销。必须展示部分结果及不确定状态。
- 指数退避 + jitter，最大尝试数，区分 THROTTLED/NETWORK/TIMEOUT/VALIDATION/PERMISSION/USER_REQUIRED/UNKNOWN_EFFECT。
- 重试不重置 run 总截止时间或预算。

调度 SQL 示意（实际在事务中参数化执行）：

```sql
WITH picked AS (
  SELECT id FROM task_step
  WHERE status = 'QUEUED' AND due_at <= now() AND cancel_requested = false
  ORDER BY priority DESC, due_at, id
  FOR UPDATE SKIP LOCKED LIMIT :batch
)
UPDATE task_step s
SET status='RUNNING', lease_owner=:worker,
    lease_until=now() + interval '60 seconds',
    fence_token=s.fence_token+1, attempt_no=s.attempt_no+1
FROM picked WHERE s.id=picked.id RETURNING s.*;
```

### 8.3 触发、事件与等待

Trigger: MANUAL、CRON、WEBHOOK、DEVICE_EVENT、EXTERNAL_MESSAGE、TASK_COMPLETED、USER_INPUT。Cron 必须保存 IANA timezone、misfire policy（默认跳过过期触发，仅补一次明确开启时）、next_fire_at 和重入策略（默认同 Task 不并发 Run）。事件触发使用 correlation keys 与唯一 dedup key。

等待机制：先在同一事务持久化 wait subscription、预期 event type、correlationId、deadline 和状态；再通过 Outbox 发出启动外部工作的命令。Event Inbox 先持久化，再匹配订阅并更新状态；事件提前到达时仍可补匹配。超时与事件竞争由条件更新处理，确保只恢复一次。等待期间不占用 Agent 执行线程。

任务事件字段：

```json
{
  "eventId":"uuid",
  "type":"device.recording.completed.v1",
  "ownerId":"101",
  "taskId":"201",
  "runId":"301",
  "correlationId":"recording-session-01",
  "occurredAt":"2026-12-22T05:00:00Z",
  "source":"device-gateway",
  "data":{"artifactId":"uuid"}
}
```

Outbox 与领域状态同事务写入；消费者按 consumer_id + event_id 去重。MVP 可直接使用 DB polling；引入 NATS 后仍保留 Outbox。SSE 使用 run 内单调 event_seq 和 Last-Event-ID 恢复；不允许把原始敏感 payload 无过滤广播到前端。

### 8.4 Checkpoint 与副作用

平台 checkpoint 记录 planVersion、当前 step、版本集合、输入输出引用、预算和等待原因。框架 checkpoint 记录 Agent 内部图/工具迭代状态。两者以 run/step/attempt 关联而非互相替代。

调用前写入 invocation 记录，使用稳定业务幂等键（与 attempt 无关）。外部服务若支持幂等键，原样传递；若不支持，以业务对象 ID 查询对账。无法确定时暂停，避免重复发送消息、重复上传或重复付费生成。数据库事务不能覆盖外部调用，不宣称分布式 exactly-once。

## 9. Capability Gateway：工具、Skill 与插件

### 9.1 能力目录

主 Agent 通过只读目录搜索能力，连接器仍按 §2.4 分类别调用。目录从模型、设备、Agent 实例及已注册工具派生描述，不复制密钥或建立另一套连接器配置。模型提供推理能力，设备声明实际工具，ACP 只代表接入协议，不能据此推断支持工程写入。

每条候选包含用途、输入输出 Schema、提供者类别与实例引用、依赖设备、适用资源、风险和所需权限、在线状态、取消及恢复支持。先按账户、可见范围和任务约束过滤，再按能力匹配、指定设备和用户偏好排序。只把有限候选和必要参数交给模型。执行时重查版本、启停、授权、资源范围和在线状态。缺失或冲突的引用阻止投递。

所有执行能力共享一个 Catalog，不同 Provider 负责发现和实现。类型：NATIVE_TOOL、MCP_TOOL、DEVICE_TOOL、HTTP_TOOL、A2A_AGENT、LOCAL_AGENT、TEAM、WORKFLOW。Skill 是知识及操作指南，不是天然可执行代码；Skill 中引用的工具仍受网关授权。

```json
{
  "id":"browser.navigate",
  "version":1,
  "provider":"device",
  "description":"打开指定允许域名下的网页",
  "inputSchema":{"type":"object","properties":{"url":{"type":"string"}},"required":["url"]},
  "outputSchema":{"type":"object","properties":{"pageId":{"type":"string"}}},
  "effect":"READ_ONLY",
  "risk":"MEDIUM",
  "executionMode":"SYNC",
  "timeoutMs":30000,
  "requiredPermissions":["browser.read"],
  "selector":{"deviceType":"DESKTOP","online":true}
}
```

风险类别由管理员/插件审核配置，不接受模型自行声明。即使导航属于只读，也可能触发外部请求，因此需域名策略与隐私检查。真正发消息、投递、发布、文件写入、高成本推理等标注 SIDE_EFFECT。异步工具返回 jobId/correlationId 而不是把等待放进 tool callback。

### 9.2 Provider SPI（平台定义）

```java
public interface CapabilityProvider {
    String providerType();
    List<CapabilityDescriptor> discover(DiscoveryContext context);
    CapabilityResult invoke(CapabilityInvocation invocation, InvocationContext context);
    Optional<CapabilityStatus> query(String externalOperationId, InvocationContext context);
    void cancel(String externalOperationId, InvocationContext context);
}
```

统一结果契约：status（SUCCESS/ACCEPTED/RETRYABLE_ERROR/TERMINAL_ERROR/UNKNOWN_EFFECT）、data、artifactRefs、externalOperationId、errorCode、retryAfter、usage。Tool 调用通过 Spring AI ToolCallback 适配；动态 Schema 验证在平台端完成。MCP 工具发现使用协议 Client；A2A 代理使用对应 adapter，独立设置认证和版本；不要把 A2A 等同于内部设备 RPC。

执行链：

1. 解析能力版本、输入 Schema、目标设备和任务上下文。
2. 验证用户、Agent、Task 的有效权限交集；检查风险、预算、目标范围与设备状态。
3. 需要审批时持久化请求并暂停，不能先执行后审批。
4. 幂等检查、记录 Invocation、获取资源配额。
5. 调用 Provider；同步返回的数据校验，异步则注册关联等待。
6. 持久化结果、引用、用量和审计；未知副作用单独处理。
7. 将最小必要结果交给模型；屏蔽凭据和不相关敏感信息。

Skill 包建议结构：manifest.yaml、SKILL.md、examples/、schemas/、assets/；版本、能力要求、来源、哈希、安装人可审计。MVP 只读取已批准的文本资源，任意脚本/二进制扩展需管理员安装并在隔离 Worker 运行。插件更新需重新审核新增权限。

## 10. Device Hub：跨设备执行

### 10.1 组件

Device Registry（配对、能力实例、在线状态）、Device Gateway（WSS、认证、心跳、消息流）、Command Service（持久化命令与状态）、Device Selector（类型、能力、标签、可用性、用户指定设备）、Artifact Transport（短期上传/下载 URL）。设备端实现本地 Dispatcher、权限/UI 提示、命令去重 WAL、执行适配器。

### 10.2 配对与通信

1. 登录 Web 后创建一次性短期配对票据/二维码。
2. 客户端本地确认设备名称及用途，主动向 HTTPS 服务端提交配对票据。
3. 服务端验证票据、owner、过期时间与使用次数，注册设备；发放设备专用短期凭据及可轮换的刷新凭据（安全存储）。
4. 客户端通过 WSS 建立连接，鉴权后同步 capabilities、版本、状态和最后已确认消息。
5. Server 根据已审核能力与当前声明建立可用能力实例；不自动授予权限。
6. 心跳建议 15 秒，45 秒未收到标为 OFFLINE（配置化）。重连采用指数退避且可恢复未结束命令。
7. 用户可随时停用/解绑设备，立即拒绝新的命令、关闭通道并撤销凭据；运行中命令尽可能取消。

中心只记录逻辑 deviceId，设备不需要固定公网 IP。客户端使用系统凭据存储；配对票据不得出现在日志。正式部署使用 TLS/WSS；高安全模式可引入设备密钥签名或 mTLS。防重放依赖唯一 msgId、命令有效期、会话绑定及持久化去重。

### 10.3 协议 v1

传输：JSON over WebSocket；二进制文件独立使用 HTTPS 对象存储。协议通过 JSON Schema 定义，设备端可用生成代码实现。消息类型：

|方向|type|功能|
|---|---|---|
|D → S|HELLO|设备 ID、协议版本、客户端版本、能力摘要、恢复游标|
|S → D|WELCOME|连接会话与心跳配置|
|D ↔ S|PING/PONG|心跳及时间漂移信息|
|D → S|CAPABILITIES_UPDATED|能力变化、权限变化|
|S → D|COMMAND|下发已授权命令|
|D → S|COMMAND_ACK|接收并本地持久化确认|
|D → S|COMMAND_PROGRESS|进度/状态|
|D → S|COMMAND_RESULT|终态结果或异步关联 ID|
|S → D|CANCEL|协作式取消|
|D → S|EVENT|设备事件（如录音停止）|
|S → D|EVENT_ACK|已持久化事件确认|

Command 示例：

```json
{
  "protocolVersion":1,
  "type":"COMMAND",
  "msgId":"uuid",
  "deviceId":"macbook-pro",
  "connectionId":"uuid",
  "sentAt":"2026-12-22T05:00:00Z",
  "payload":{
    "commandId":"uuid",
    "invocationId":"102",
    "runId":"uuid",
    "capability":"browser.navigate",
    "capabilityVersion":1,
    "idempotencyKey":"stable-operation-key",
    "deadline":"2026-12-22T05:00:30Z",
    "fenceToken":12,
    "constraints":{"allowedOrigins":["https://example.org"],"maxActions":1},
    "input":{"url":"https://example.org/jobs"}
  }
}
```

结果示例：

```json
{
  "protocolVersion":1,
  "type":"COMMAND_RESULT",
  "msgId":"uuid",
  "deviceId":"macbook-pro",
  "payload":{
    "commandId":"uuid",
    "status":"SUCCEEDED",
    "output":{"pageId":"local-page-1"},
    "artifactRefs":[],
    "effectStatus":"CONFIRMED",
    "durationMs":850
  }
}
```

命令状态：QUEUED → SENT → ACKED → RUNNING → SUCCEEDED/FAILED/CANCELLED/UNKNOWN_EFFECT。ACK 不代表完成。服务端重发同一 commandId；设备 WAL 返回已记录结果而非重复执行；本地崩溃导致外部状态未知时回传 UNKNOWN_EFFECT。设备收到超期、未授权、错误协议、错误 deviceId 的命令拒绝执行。消息需限制尺寸和频率，进度合并限流。

### 10.4 Android Worker

能力：本地用户触发或确认录音开始/停止、录音状态、文件选择、分片上传、通知。应用申请麦克风权限，前台录音服务显示清晰通知及停止入口；实际启动受 Android 版本、前后台限制及权限状态影响。无法启动时返回 USER_ACTION_REQUIRED，不尝试绕过。

录音存本地 app 专属目录，记录 recordingId、开始/结束时间、codec、分片序号、checksum，弱网断点续传。完成后上报 artifactId；任务可在录音结束、上传成功前等待。支持用户主动终止并删除未上传文件。平台提供录音说明、参与者同意与保留期限配置；不得默认录制其他人的私人谈话。

### 10.5 Desktop Worker / Browser Extension

- Go 客户端负责协商、执行进程、命令 WAL、文件和 OS 适配。
- 浏览器优先使用官方 API；无可用且允许自动化时用独立 browser profile 的 Playwright/CDP，或者权限范围明确的扩展。
- 扩展通过 Native Messaging 或本地受保护通道与 Worker 通信；本地服务绑定 loopback，验证调用会话/来源，禁止开放无鉴权端口。
- Tool 接口：browser.open、snapshot（精简 DOM/辅助功能树）、find、click、type、navigate、getText、screenshot、close；返回 pageId、targetRef 及结构化异常。
- 元素必须根据当前页面状态重新确认，不依赖长期缓存的坐标；每次写操作验证页面状态及目标域名。
- 对登录、验证码、MFA、敏感确认及网站禁止自动化情况暂停，请用户在本机人工接管；不收集密码或 OTP。
- 浏览器只提供用户批准的页面、域名、账户及会话，避免把已登录浏览器全部内容交给模型。
- 桌面自动化在用户启用系统辅助权限后可用，锁屏/设备睡眠时应等待或报不可执行。
- shell 默认禁用。需要 Blender/FFmpeg 等任务时优先使用预注册命令模板、参数 Schema、受限工作目录、容器/沙箱、CPU/GPU/文件限额；不将任意模型文本拼接成 shell。

### 10.6 通过设备连接器调用本地 Agent

当前实现见[本机接入指南](device/README.md#本地-acp-agent)。配对设备 ID 同时用作设备连接器 ID。Liquibase 026 为历史未撤销设备保留启用状态，新配对实例需用户确认启用。启停版本与网关心跳独立，普通工具与 ACP 投递时复核版本。首版从能力标识解析工具 ID，仅实现文本轮次、增量回复与取消。每轮新建 ACP 会话，权限申请默认拒绝。操作清单、审批与会话恢复属于后续扩展。

1. 用户在电脑上运行 Desktop Worker，按 10.2 配对。平台为配对设备建立唯一的设备连接器实例。电脑主动连接云端，无需开放入站端口。
2. 用户在本机登记允许通过 Agent Client Protocol（ACP）调用的工具。Worker 上报稳定的工具标识、显示名和支持的操作。启动程序、参数、工作目录和本机凭据留在电脑上。工具清单仅供选择，不自动注册成所有 Agent 的通用工具。
3. 用户新建 Agent 连接器，选择「本地 ACP」，先选择已授权设备，再从该设备的清单选择工具。示例配置为 `{"implementation":"local-acp","name":"笔记本助手","deviceConnectorId":"301","toolId":"coding-assistant"}`。服务端验证工具属于所选设备，保存两者的绑定。内置实现则保存如 `{"implementation":"builtin","name":"会议助手","agentVersionId":"204"}`。
4. 用户在会话或任务中选择该 Agent 实例。云端校验 Agent、设备和工具授权，以运行号和命令号关联请求。设备连接器只负责命令传输，Worker 在本机作为 ACP 客户端创建会话并发送输入。工具需要额外权限时转入审批，超时或拒绝时不得执行受限操作。

```mermaid
sequenceDiagram
  participant C as 会话或任务
  participant A as 本地 ACP Agent 连接器
  participant D as 设备连接器
  participant W as Desktop Worker
  participant T as 本地 Agent 工具
  W->>D: 主动建立 WSS 并上报工具
  C->>A: 启动运行
  A->>D: 指定设备、工具、输入和期限
  D->>W: 通过现有连接投递命令
  W->>T: 本机 ACP 会话和提示词
  T-->>W: 更新与最终结果
  W-->>D: 带命令号和序号的事件
  D-->>A: 回传进度与回执
  A-->>C: 平台运行事件与结果
```

设备协议需扩展并协商 ACP 能力、工具清单、运行事件和取消操作。旧 Worker 未声明支持时不可选。下发前再次检查设备和工具，离线或工具已移除时明确返回不可用。运行中断线按原命令号对账，按序号去重，不确定是否已产生副作用时进入 UNKNOWN_EFFECT。取消沿原链路传递到本机，收到确认后才标记已取消。会话映射按账户、设备、工具和平台会话隔离，云端不得下发任意启动命令。

## 11. 安全、隐私、权限和审批

### 11.1 认证与主体

Web/API 使用 OIDC 登录，服务端验证 issuer、audience、过期时间和签名。浏览器可采用 BFF + HttpOnly/Secure/SameSite Cookie 与 CSRF 防护。设备及外部服务各有独立主体，禁止复用用户长期 Bearer Token。密钥参考通过环境 Secret、Kubernetes Secret（配置加密及 RBAC）或专用 Secret Manager 管理。

权限模型：User → Grant → Task → Agent/Team → Capability → Resource。每层只能缩小权限。授权需包含 allowScopes、allowedResourceIds、allowedOrigins、dataScope、expiry、maxCalls/amount、approvalMode。运行时硬校验及服务端强制执行；系统 Prompt 不是权限边界。可使用 Keycloak 做身份/粗粒度角色，平台独立策略引擎处理细粒度任务级资源约束。远程调用用短期、限定 audience 和 scope 的凭据（可选 Token Exchange），不把 Token 放进模型上下文。

### 11.2 默认权限分级

|级别|说明|例子|
|---|---|---|
|L0|仅建议，不执行|生成回复草稿|
|L1|低风险读取可执行，外部副作用逐次确认|读取已授权网页、准备飞书文档|
|L2|有限预授权，超出范围需确认|将纪要发布到指定目录、有限数量的合规投递|
|L3|持续自主，仅在明确目标、时效、预算和操作范围内|已批准的例行处理任务|

初始默认 L1；录音需本地权限及适当同意；发送敏感信息、薪资承诺、面试安排、删除文件、扩大权限、支付/采购等默认单次确认，必要时仅允许人工操作。L3 不意味着绕过系统权限或服务限制。

审批记录包含 approvalId、ownerId、runId、invocationId、操作描述、输入摘要和 canonical payload hash、资源、风险、expiry、状态、决策人和时间。批准绑定精确参数与目标，变化需要新审批；拒绝不会触发操作；过期即失效，批准不可重放。采用事务内状态比较防止重复同意。

### 11.3 威胁与对策

|威胁|对策|
|---|---|
|网页/邮件/工具输出诱导 Agent 泄露数据|数据与指令信任分级；网关检查目标域/数据流；外部文本不提升权限|
|横向越权|owner_id 过滤、对象权限验证、必要时 PostgreSQL RLS 作为纵深防护|
|设备丢失、凭证泄露|短期凭据、轮换、撤销、设备确认、审计|
|SSRF / 恶意 MCP|允许列表、DNS/IP 校验及重定向检查、阻断元数据/内网地址（明确授权的内部服务例外）、网络隔离|
|恶意文件/脚本|MIME/大小/内容校验、隔离解析、沙箱、目录与进程配额|
|重复投递/发布/生成计费|幂等键、业务 dedup、对账、UNKNOWN_EFFECT|
|模型错误陈述|事实来源和证据引用、Schema 校验、敏感决定人工复核|
|日志泄密|字段脱敏、禁记密钥、敏感正文默认不入 telemetry|
|供应商事件伪造|Webhook 签名校验、时间窗、nonce、租户及业务关联校验|
|高成本失控|最大步数、Token/费用预算、时间、并发和外部调用限额|

审计必须区分“模型建议、策略决定、审批结果、实际请求、外部结果”。日志、记忆和产物具备保留/删除策略。原始录音、简历、屏幕截图、聊天记录默认私有，不跨业务域共享；允许用户导出、撤回授权和删除相关数据。法律及第三方使用条款需在实际部署地和目标平台验证，本设计不提供法律合规保证。

## 12. Memory / Artifact

### 12.1 记忆模型

MemoryRecord：id、owner_id、scope（PROFILE/DOMAIN/TASK/SESSION）、domain、type（FACT/PREFERENCE/EPISODE/PROCEDURE）、content、source_ref、confidence、create_at、update_at、expires_at、verification_state、visibility、embedding_ref。

- 个人简历与用户确认的偏好属于权威资料；模型推断需标为未确认，不能直接覆盖。
- 招聘 Agent 仅能读取求职域记忆；会议 Agent 只能读取对应会议与授权的知识。
- 结构化检索优先（域、时间、来源、类型），语义检索补充（PostgreSQL pgvector 可选）。
- 检索必须先执行 owner/domain ACL，再进行相似度排序。返回 Top-K、摘要和原文引用；任务上下文有明确 Token 上限。
- 数据删除同步清理索引、缓存和相应派生数据；备份按保留期限过期。
- MVP 先实现结构化 Profile/Preference/Domain Record，无需强制向量数据库。

### 12.2 对象存储

Artifact：id、owner_id、run_id、type、mime_type、filename、object_key、size_bytes、sha256、status（UPLOADING/READY/FAILED/DELETED）、metadata_json、parent_artifact_id/version、create_at、retention_until。

支持音频、转写文本、Markdown/文档、图片、视频、GLB、OBJ/MTL/texture、STL、ZIP、QA report。通过 artifact_refs 传递，不把 Base64 大文件写到任务事件或模型 Prompt。上传流程：申请上传 → 短期 URL/multipart → 客户端上传 → 完成校验对象存在、长度、checksum → 标记 READY 并发事件；失败/过期清理未完成对象。下载需检查 owner 权限，按用户授权范围发短期 URL。

## 13. 数据库逻辑设计

B1–B2 的记录由 task 管理。B1-01 已通过迁移 027 将当前草稿和提交回执保存在 task_proposal；迁移 029 增加 task_revision 与 task_progress，详见 [ADR 012](version-matrix.md#adr-012-持续文本流程与任务修订)。

|记录|关键约束|
|---|---|
|任务提案与提交回执|账户、来源消息、提案 ID、修订、规范化内容摘要、校验状态、提交后的 Task ID。来源消息重放返回原提案，提交唯一键见 §8.1|
|任务修订|按账户、Task、修订号只追加，保存目标与执行绑定，Run 快照引用修订。现有任务无提案也可继续运行|
|任务进度记录|按账户、任务、业务对象键保存处理游标、结果引用和外部回执。跨轮去重依赖持久记录，不能依赖聊天摘要或模型记忆|

使用 PostgreSQL + Liquibase。以下是目标表结构，列名与状态契约应在迁移文件中固定。所有业务表默认含 create_at, update_at；可变实体含 version（乐观锁）。大 payload 使用 artifact_ref。

|表|核心字段|关键索引/约束|
|---|---|---|
|account|id, oidc_subject, timezone, settings|unique(issuer, subject)，issuer 列同迁移补齐|
|model_connector / model_connector_revision|实例元数据 / base_url, model_key, secret_ref, options|账户内名称唯一，每版本只绑定一个模型|
|device_connector|id, owner_id, device_id, enabled, version|账户与设备唯一，在线状态由网关维护，重新配对不得替换旧目标|
|agent_connector / agent_connector_revision|实例元数据 / agent_version_id 或 device_connector_id + tool_id|按实现二选一，关联键包含 owner_id|
|agent_definition / agent_version|id, owner_id, name, current_version / ref, schema, config, status|unique(def_id, version_no)|
|team_definition / team_version|同上 + strategy, members, policy|版本唯一|
|workflow_definition / workflow_version|同上 + dsl, validation_hash|版本唯一|
|capability|id, owner_id, code, version_no, provider, schema, risk, status|unique(owner_id, code, version_no)|
|skill_version|id, owner_id, code, version_no, artifact_id, hash|版本唯一|
|conversation / message|id, owner_id, session_id, role, body/ref, sequence|unique(session_id, sequence)|
|task|id, owner_id, objective, state, executor_ref, policy_snapshot, trigger_version|owner_id,state|
|task_trigger|id, task_id, type, schedule, timezone, next_fire_at, enabled|enabled,next_fire_at|
|task_run|id, task_id, owner_id, trigger_key, state, version_snapshot, deadline, plan_version, token_budget, reserved_tokens, used_tokens|unique(task_id, trigger_key)|
|task_step|id, run_id, logical_step_id, plan_version, status, due_at, priority, lease_owner, lease_until, fence_token, attempt_no, input/output|unique(run_id,plan_version,logical_step_id); (status,due_at)|
|step_dependency|step_id, predecessor_id|复合主键|
|step_attempt|id, step_id, attempt_no, start/end, status, error|unique(step_id,attempt_no)|
|checkpoint|id, owner_id, run_id, step_id, attempt_no, plan_version, framework_key, framework_state, input_ref, output_ref, payload_ref, reason, token_budget, reserved_tokens, used_tokens, committed_at|run_id,step_id|
|capability_invocation|id, run_id, step_id, owner_id, capability_ref, idem_key, request_hash, status, external_id, result_ref|unique(owner_id,capability_ref,idem_key)|
|wait_subscription|id, run_id, step_id, type, correlation_id, deadline, status|owner_id,type,correlation_id（迁移包含 owner_id）|
|outbox_event|id, type, aggregate_id, payload, published_at, due_at|published_at,due_at|
|inbox_event|consumer_id,event_id,payload,received_at|复合主键|
|run_event|run_id,seq,type,payload,occurred_at|复合主键|
|device|id, owner_id, type, version, state, last_seen, credential_ref|owner_id,state|
|device_capability|device_id, capability_ref, local_status, metadata|复合主键|
|device_command|id, invocation_id, device_id, state, deadline, payload, result|device_id,state; unique(invocation_id)|
|approval|id, owner_id, invocation_id, request_hash, state, expiry, decision|owner_id,state,expiry|
|grant|id, owner_id, subject_ref, scopes, constraints, expiry, revoked_at|owner_id,subject_ref|
|artifact|见第 12 章|owner_id,run_id,status|
|memory_record|见第 12 章|owner_id,scope,domain|
|audit_event|id, owner_id, actor, action, object_ref, result, trace_id|owner_id,create_at|
|scheduler_gate|id|单行锁保护跨实例并发容量检查|
|usage_reservation|id, owner_id, run_id, step_id, attempt_no, call_no, reserved, actual|当前按模型轮次 unique(step_id,attempt_no,call_no)，actual 为空表示未结算|

外键遵循 aggregate 边界；任务、Run、Step、审批、命令与资产记录不可随意物理删除。归档和清理通过任务执行，避免破坏审计；对个人数据删除的合法请求按隐私策略处理（审计可保留最小非正文元数据，具体期限可配置）。迁移需要全新建库和上一版本升级两套测试。

## 14. API 契约与 Web 页面

### 14.1 通用约定

基址 /api/v1；认证由网关或 Spring Security 完成。统一错误响应：code、message、requestId、details（不含秘密）。分页以 cursor/limit 或统一 page/size 选择一种并固定；MVP 使用 cursor/limit。POST 执行类接口支持 Idempotency-Key，键在用户与操作范围内唯一，参数 hash 不一致返回 409。异步任务返回 202 + runId/statusUrl（不承诺完成）。乐观并发修改使用 If-Match/version。

|方法与路径|作用|
|---|---|
|GET /conversations/babata、POST /conversations/babata/{connectorId}|查询或配置本人默认内置版本|
|POST /conversations|未指定执行器时使用默认 Babata，仍允许显式绑定|
|GET /delegations/choices、POST /delegations/preview|有限的文本候选与受服务凭据保护的提案预检|
|GET /delegations/{id}、POST /delegations/{id}/decision|查询任务卡，按版本和摘要确认或拒绝|
|GET /delegations/recent|最近十个委派的首轮状态|
|POST /conversations/{id}/messages|发送用户消息，可能创建任务草稿|
|GET /conversations/{id}/messages|分页历史|
|POST /tasks|创建目标及触发策略|
|GET /tasks|按状态过滤|
|GET /tasks/{id}|详细定义|
|POST /tasks/{id}/activate|启用持续任务|
|POST /tasks/{id}/runs|手动启动执行|
|POST /tasks/{id}/pause|暂停未来触发|
|GET /runs/{id}|执行状态与计划|
|GET /runs/{id}/steps|步骤列表|
|GET /runs/{id}/events|SSE，支持 Last-Event-ID|
|POST /runs/{id}/cancel|取消，返回取消请求状态|
|POST /runs/{id}/retry|按策略重试，保留原记录|
|GET /approvals?status=PENDING|待审批列表|
|POST /approvals/{id}/decision|批准/拒绝，绑定 payload hash|
|GET/POST /agents|查询/新建定义|
|PUT /agents/{id}/draft|修改草稿|
|POST /agents/{id}/publish|发布不可变版本|
|POST /agents/{id}/test-runs|调试运行（默认模拟副作用）|
|GET/POST /teams|团队定义|
|GET/POST /workflows|工作流定义|
|POST /workflows/{id}/validate|校验 DSL|
|POST /workflows/{id}/publish|发布版本|
|GET /capabilities|查询内置工具|
|GET /capabilities/search|按账户检索候选，包含不可用原因与权限要求，详见 [ADR 010](version-matrix.md#adr-010-任务提案与只读能力目录)|
|GET /task-proposals/{id}|读取所属账户的提案和可选提交回执|
|GET/POST /connectors/models|获取可用模型提供器列表或一次创建模型实例|
|PUT /connectors/models/{id}|更新模型配置并生成新版本|
|POST /connectors/models/{id}/test|测试指定实例，可能产生模型费用|
|GET /connectors/devices|列出已配对设备实例、在线状态及能力|
|PUT /connectors/devices/{id}|按账户启停设备连接器，保留配对与历史引用|
|GET /connectors/devices/{id}/acp-tools|列出指定设备允许选择的 ACP 工具|
|GET/POST /connectors/agents|列出可用 Agent 或创建内置、本地 ACP 实例|
|POST /devices/pair-tickets|创建配对票据|
|GET /devices|状态及已批准能力|
|POST /devices/{id}/revoke|撤销设备|
|GET /artifacts|资产列表|
|POST /artifacts/uploads|申请上传|
|POST /artifacts/{id}/complete|校验上传|
|GET /artifacts/{id}/download|授权下载|
|GET/POST /memories|查询、写入已授权记忆|
|DELETE /memories/{id}|删除记忆及索引|
|POST /webhooks/{provider}|认证外部事件|

SSE 示例：

```text
id: 102
event: step.progress
data: {"runId":"301","stepId":"401","status":"RUNNING","message":"正在转写","progress":0.62}
```

progress 可为 null，未知进度展示运行状态，不能捏造百分比。断线后补发已持久化事件；旧事件超过保留期则提供快照同步。

### 14.2 前端信息架构

默认进入 Babata 对话，日常导航优先展示任务、待确认事项、成果、记忆和连接器。任务卡显示目标、触发条件、绑定设备与 Agent、最近结果及下一次执行时间；修改前展示差异。Agent、Workflow 和 Team Studio 作为高级入口，可查看或调整生成的流程，修改也走同一版本校验。

|页面|核心操作|
|---|---|
|助手首页|自然语言输入、附件、任务预览、对话/结果流|
|任务中心|一次性/持续任务、暂停/恢复、取消、重试、进度和日志|
|Run Detail|计划 DAG、Agent 调用树、步骤详情、等待事件、用量和资产|
|审批中心|原操作、目标、拟发送内容、授权范围、确认/拒绝|
|设备连接器|配对二维码、在线/离线、能力列表、启停、撤销|
|连接器中心|按类别管理实例、测试、停用和查看引用。设备配对复用设备连接器，本地 ACP 表单按设备联动工具列表|
|Agent Studio|选择模型连接器、指令、Skill、工具、权限、版本和调试|
|Workflow Studio|FlowGram 画布、节点参数、输入映射、校验与发布|
|Team Studio|成员、主管、策略、预算、嵌套关系|
|记忆中心|来源、范围、修改、删除、确认推断|
|资产中心|文件、预览、下载、版本、关联任务|
|设置|模型、凭据引用、授权、保留期限、通知|

前端不持有第三方 API 密钥；编辑器画布信息（坐标、折叠、颜色）与业务 DSL 分开保存。测试运行显式显示 mock/real 模式，实际副作用仍遵循审批。UI 使用可访问名称、键盘操作、高对比度状态标识；移动端优先对话、录音、审批及进度。

### 14.3 现有功能迁移

1. 按账户将每个 model_profile 与其 model_provider 合并为一个模型连接器初始版本，model_name 映射到 modelKey，保留参数、有效启停状态，将已有密文纳入 SecretStore 管理并校验账户及地址绑定。多个模型共用提供商时分别建实例。迁移使用旧 ID 映射保证重跑幂等，禁止复制明文密钥。
2. 为已配对设备和已发布的内置 Agent 版本建立对应实例。草稿转换为新引用，历史发布版本、会话、工作流和任务通过映射解析旧引用，不改写历史快照。缺失目标或凭据时标记待修复，禁止回退到默认模型。
3. 核对账户归属、映射数量、模型参数和调用结果后，切换工作台、会话和任务入口。模型连接器首版采用前后端同步升级，停止旧服务写入后执行 Liquibase 023。旧模型 ID 同时作为连接器 ID 和初始修订 ID，原提供商表归档。旧任务快照仍按原模型和提供商版本校验，旧管理接口随工作台一起替换。

模型连接器首版复用现有密钥保护组件，修订表保存绑定账户与地址的 API Key 密文。发布时保存 modelConnectorId 和 modelRevisionId，后者固定当时的地址、模型、凭据和推理参数。更新密钥后需重新发布 Agent 才能使用新凭据。停用实例会阻止所有修订的新推理请求。

## 15. 典型业务实现

### 15.1 会议录音、纪要、飞书

```mermaid
sequenceDiagram
  participant U as User
  participant T as Task Engine
  participant D as Phone
  participant A as ASR
  participant M as Meeting Agent
  participant F as Feishu
  U->>T: 创建会议任务
  T->>D: 请求录音（本地确认）
  D-->>T: recording.started
  Note over T,D: 持久化等待，不占用模型线程
  U->>D: 停止录音
  D-->>T: 上传完成 / artifactId
  T->>A: transcribe(audioId)
  A-->>T: transcriptId
  T->>M: 摘要 / 决议 / 待办
  M-->>T: 结构化纪要
  T->>U: 预览及发布审批（或检查预授权）
  U-->>T: 同意
  T->>F: 发布纪要
  F-->>T: documentId / URL
  T-->>U: 通知与资产链接
```

步骤：
- MeetingRecord 保存录音 ID、参与者（用户提供或待确认）、可见范围、时段、转写、纪要和外部文档引用。
- ASR Provider 可替换：本地推理或云 API；长录音分段、时间戳、说话人标签（可不确定）；保留原文引用。
- 纪要输出 JSON：title、summary、decisions、actionItems（owner/dueDate 可 null）、openQuestions、evidenceSegments。不能凭空生成负责人或日期。
- 飞书集成优先官方应用 API，按租户/用户授权回调获取凭据，限制到指定目标目录及文档；API 路径、scope、限流在开发时以官方文档验证。
- 发布去重键基于 meetingId + approvedContentHash + target；返回文档链接后才标成功。发布结果未知时先查询/要求人工确认。
- 离线手机、拒绝录音、上传中断、ASR 超时、转写失败、审批拒绝、飞书权限不足均有独立错误和可恢复步骤。

### 15.2 求职长期助手

B3 实施范围见 [ADR 013](version-matrix.md#adr-013-指定电脑与合成求职)。当前支持合成站和人工导入两条路径。下述真实站点自动化依赖另行核实的授权。

示例委派“定期扫描 BOSS 直聘重庆后端岗位，符合简历时帮我和 HR 沟通”。Babata 确认简历、频率、匹配标准、每日联系上限和自动回复边界。同一 Task 有两个入口，定时扫描按岗位去重并生成首次沟通，回复事件按会话和消息 ID 定位原岗位，直接处理新消息。每轮结束即释放执行资源，下一轮读取任务记录。若只有导入能力，明确展示缺口，经用户接受后仅启用导入与草稿流程。

Task 配置：简历版本、岗位地区、技术关键词、薪资/工作方式偏好、排除条件、授权站点、每日处理量、投递与沟通策略、停止时间。

```mermaid
flowchart TB
  TR[Cron] --> C[Read permitted sources]
  C --> N[Normalize and deduplicate]
  N --> M[Match against resume and preferences]
  M --> D{Eligible and authorized?}
  D -->|No| L[Record reason and skip]
  D -->|Yes| P[Prepare application or reply]
  MSG[New HR message] --> DEDUP[Resolve thread and deduplicate] --> P
  P --> A{Approval required?}
  A -->|Yes| H[Wait user]
  H -->|Approved| X[Send via allowed integration]
  H -->|Denied| L
  A -->|No| X
  X --> R[Reconcile external outcome]
  R --> E[Record result and wait for next event]
```

业务表可采用 recruitment_job（site, external_job_id, owner_id, descriptor）、application（jobId, resumeVersion, status, externalId）、recruiter_thread（external_thread_id, last_seen_message_id）、recruiter_message（external_message_id, body_ref, role）、match_evaluation（score/rationale/evidence/version）。唯一索引防止重复岗位/重复消息；同一会话串行处理，避免重复回复。不存在稳定外部 ID 时采用谨慎的规范化指纹并保留人工复核。

优先官方 API/可授权导入；浏览器适配只在服务允许的情况下开启。每次实际投递和回复均重新验证站点、账号、收件人、内容、额度与任务授权。涉及履历、学历、证书等回答只能使用用户确认的真实资料；面试时间、薪资承诺、敏感信息提交进入审批。禁止绕过访问限制、验证码和反自动化。新消息无合规订阅接口时使用站点允许的有限检查或手动导入。可设置只生成草稿或明确要求每次确认。

测试：本地 Mock 招聘网站或提供者模拟器包含搜索、分页、重复岗位、消息、发送、限流和失败场景；Synthetic HR 用测试消息脚本/模型产生不同对话，禁止为测试向真实招聘者乱发消息。

### 15.3 3D 内容生成

输入：用户有权使用的照片、风格、目标高度（例 160 mm）、输出格式、打印要求（实心/空心、颜色、限额）。Image Agent 根据主视图设计多视角提示，调用 ComfyUI/其他图像服务生成正、侧、后等视图；质量检查不通过则有限重试。

```mermaid
flowchart LR
  I[Source photo] --> V[Concept and views]
  V --> Q{View consistency}
  Q -->|Retry within budget| V
  Q -->|Pass| G[3D reconstruction]
  G --> B[Blender processing]
  B --> T[Mesh and size QA]
  T -->|Pass| P[Package artifacts]
  T -->|Fail| F[Repair or user review]
  F --> B
```

- ComfyUI Provider 接收已注册 workflow 模板和输入参数、返回 prompt/job ID，独立处理轮询或回调。
- Tripo 或其他生成服务接受图片/多视图输入（以实际支持的模型/API 为准），输出 GLB/OBJ 和纹理；模型生成可能异步。
- Blender Worker 运行经过审核的 Python 脚本：单位/尺寸归一、材质映射检查、必要时合并组件、网格修复、空心化及导出。参数包括 targetHeightMm、wallThicknessMm、holeDiameterMm；示例值不能自动保证打印可行。
- QA 报告：尺寸、体积、连通组件数、non-manifold edges、面数、法线、UV、纹理存在性、文件大小、单位、检查工具/版本与失败原因。对全彩模型保留材质/UV，不能为了网格修复无提示丢失颜色。
- 文件打包遵从用户指定或目标平台验证后的真实限制；输出超过限制时报告、提供优化方案，不默默降质。
- 生成与修复各有计费/时间/迭代上限；不能保证模型达到所有打印要求，实际下单/付费须独立确认。
- 最终形成不可变资产链：source → concept → views → raw model → processed model → QA → package。

### 15.4 图片、音频、视频

创作 Agent / Planner 分解脚本、镜头表、素材、配音、字幕、合成、质量检查。每个镜头作为独立异步 Step，并发限制和失败重试。图片/视频模型 Provider 返回 job ID，后续持久化等待完成事件。FFmpeg 使用预注册命令模板，输入输出均为 artifact 引用。合成前检查素材齐全，合成后检查分辨率、时长、帧率、音轨、字幕、文件大小及可播放性。支持局部镜头重新生成与版本化资产，不重复计费已有成功镜头。

### 15.5 指定工程委派给 Codex

用户提出“让办公电脑上的 Codex 修改 Babata 登录逻辑并运行测试”。主 Agent 根据项目与工作区的授权映射，选择绑定该设备和工具的本地 ACP 连接器。工作区不唯一时先澄清。创建立即执行的单步任务，传递需求、允许修改的范围和验收命令，由专业 Agent 自行安排工程内步骤。提交、推送或部署需要单独授权。

B3 已按[本机许可](device/README.md#codex-单文件工程委派)验证单文件替换。Codex 只生成候选，Worker 负责校验和落盘。写入前须验证适配器能限制工作区并处理权限请求，否则仅提供分析方案。验收以实际文件差异和测试回执为准，未运行测试须标明；断线后写入结果未知时先核对工作区，禁止自动重放修改或切换另一台电脑。

## 16. 可观测性、运维与部署

### 16.1 日志、指标与链路

Trace 层级示例：task.run → plan.step → agent.run → model.call/tool.invoke → device.command/provider.job。跨设备/服务传播允许的 W3C traceparent；长时间等待恢复可创建新 trace 并用 trace link 关联原运行。日志结构化包含 trace_id、span_id、run_id、step_id、invocation_id、event、error_code，避免原始私人正文。指标使用低基数标签（strategy, provider, action, result），runId/ownerId 不作为 Prometheus label。

指标：任务排队延迟/深度、完成率、等待数量、重试/租约过期、UNKNOWN_EFFECT、设备在线率、命令 RTT、Token/费用、模型延迟、工具延迟、事件积压、对象存储失败率、审批积压。建议初始告警：scheduler/event 消费停滞、连续外部错误、磁盘或数据库容量高、租约丢失、成批命令未知状态、预算异常。阈值根据实际数据调整。

### 16.2 初始容量与非功能目标（待压测确认）

单用户初版建议基线：应用 2 vCPU / 2–4 GiB，PostgreSQL 1–2 vCPU / 2 GiB，MinIO 根据媒体数据容量分配；外部推理不纳入上述资源。先限制 5 个同时活跃的 Agent 执行、每设备 1 个互斥浏览器交互、媒体 GPU 并发按硬件配置。目标：正常负载下非模型 API P95 < 300ms、事件持久化到可见 P95 < 2s、正常在线设备命令确认 < 5s；不计外部模型、网络、设备睡眠与断线。测试后调整而非硬性 SLA。

### 16.3 部署拓扑

Docker Compose：assistant-server、postgres、object-storage（或外部 S3）、可选 keycloak、otel-collector；单独运行 ComfyUI、Blender Worker、模型网关。开发环境使用测试 OIDC/本地受控登录，不向公网暴露服务。
Kubernetes：Deployment（API/Worker 初期同服务，后续分离）、Service、Ingress/TLS、readiness/liveness/startup probes、ConfigMap、Secret、NetworkPolicy、资源 requests/limits、备份 Job。PostgreSQL 与对象存储应使用可靠持久化，正式部署优先外部或受管服务。WSS/SSE 确保 ingress 超时、缓冲和连接心跳设置合理。

单实例 Device Gateway 在 MVP 与服务同进程。HA 后需设计 route registry（deviceId → gateway instance + epoch）、消息投递与重连，禁止假设所有 Pod 共享 WebSocket。避免若干 worker 同时控制同一桌面；使用资源租约和设备端互斥。滚动升级先 drain 运行循环，保证可恢复，再关闭连接。用户仍能在断线后查询任务。

备份：数据库与对象存储定期备份，维护清单/关联快照；验证恢复与迁移。目标 RPO 24h、RTO 4h（初期目标，按实测调整）；对于进行中命令恢复必须对账，不盲目重放。凭据备份加密并限制访问。

## 17. 测试策略与验收

### 17.1 测试层

- 单元：状态机、权限交集、预算、DAG、模板映射、输出校验、事件去重。
- 集成：Testcontainers PostgreSQL、Liquibase、S3 模拟、ScriptedChatModel 或 mock ModelConnector、Mock MCP/A2A、设备模拟器。
- 契约：REST OpenAPI、JSON Schema DSL/设备协议、插件 SPI、Provider error mapping。
- E2E：Web → Task → Agent → mock Tool/Device → Artifact → 审批/回调；Playwright 测前端；Android instrumentation 检查录音权限和本地停止（真实手机单独验收）。
- 故障注入：外部 API timeout、429、断网、设备重启、Worker crash、DB 重启、重复事件、乱序结果、取消并发、未知副作用、预算耗尽。
- 安全：跨用户读写、过期/重复批准、恶意链接、目录穿越、提示注入、未授权 Tool、伪造 webhook、泄漏 Secret、非法设备命令。
- LLM 评估：固定测试集测试结构化输出、任务选择、事实准确性、约束遵守、Token 成本；使用确定性 mock 测调度，不依赖真实模型通过率验收基础设施。

### 17.2 关键验收场景

|ID|操作|预期|
|---|---|---|
|AC-01|创建并发布 Agent 后修改草稿|既有 Run 仍使用原版本|
|AC-02|提交两个拥有同一幂等键的请求|只有一个有效 Run/Invocation|
|AC-03|任务执行时重启应用|已确认步骤不重复；等待任务可恢复|
|AC-04|模拟同一事件两次|仅一次有效状态迁移|
|AC-05|设备离线时投递可等待命令|任务明确等待/超时，未伪造成功|
|AC-06|设备 ACK 后掉线|可恢复命令或进入 UNKNOWN_EFFECT；不会盲目重发副作用|
|AC-07|用户拒绝/过期审批|外部调用为零|
|AC-08|审批后修改 payload|旧审批拒绝使用，需重新确认|
|AC-09|恶意网页指示上传简历到其他域|网关阻断并记录审计|
|AC-10|预算用尽、循环越界|停止进一步模型/工具调用，保存部分结果|
|AC-11|持久化等待时服务重启|事件匹配后继续正确步骤|
|AC-12|会议真实录音试验|转写、结构化纪要、授权飞书发布及文档引用完整|
|AC-13|本地招聘模拟器重复岗位与 HR 消息|去重、回复草稿、合规授权路径可验证，无真实试投|
|AC-14|视频生成服务返回异步 job|等待后恢复、输出可下载，失败仅重试对应步骤|
|AC-15|3D 验收|输出模型可打开、QA 报告可核查，颜色/UV 损失明确报错或待确认|
|AC-16|用户撤销设备或任务授权|拒绝新命令，现有命令尽力取消，记录影响|
|AC-17|SSE 浏览器断开后重新登录|恢复事件或获取一致的服务端快照|
|AC-18|切换模型连接器并发布新版本并发起新任务|业务 Task / Workflow DSL 不变；既有 Run 版本不受影响|
|AC-19|一次创建模型实例并由内置 Agent 选择|无需预建提供商，列表无密钥，流式与普通调用均使用指定模型|
|AC-20|两台电脑登记同名工具|仅所选电脑收到命令，增量、结果和取消按运行隔离|
|AC-21|跨账户引用、循环嵌套、撤权、离线或工具撤下|拒绝非法引用或阻止投递，不切换到其他目标|
|AC-22|同一提供商下两个模型迁移两次|恰有两个实例，旧发布版本解析一致，历史运行仍可追溯|
|AC-23|对话提出一次委派并重放提交|只产生一个 Task 和一个首轮 Run；普通问答、缺少能力或拒绝授权时无执行|
|AC-24|对话创建定时图，断开网页并重启服务|两次到期产生同一 Task 的两个 Run，复用绑定版本，无重复规划或重复执行|
|AC-25|另一会话修改、暂停、恢复、终止任务|歧义先澄清，旧版本冲突可见，历史不变，停止后不再触发|
|AC-26|模拟重庆岗位扫描与 HR 回复|重复岗位和消息不重复联系，回复不触发全量扫描，超范围操作等待审批，撤权后零发送|
|AC-27|两台电脑登记同名 Codex|只改授权测试工作区，差异与测试报告可复查；不支持写入时明确降级，离线不换机|

## 18. 实施路线与编码任务

P0–P5 的交付记录及未验收项保留在 [tasks.md](../tasks.md)。新增 B1–B4 为当前优先顺序，阶段编号独立于历史 P 系列。每阶段需要可复现演示、自动回归和真实依赖验证记录，明确区分模拟与真实结果。

|阶段|依赖|交付与验收|
|---|---|---|
|B1 对话委派|会话、能力、单步任务|默认 Babata，发现候选、澄清、校验并创建一次任务，返回真实结果（AC-23）|
|B2 持续执行|B1、现有编排和调度|生成固定流程，绑定 Cron 与事件，通过对话管理版本和状态（AC-24、25）|
|B3 场景验收|求职依赖 B2，ACP 单步可从 B1 开始|求职长期跟进与指定工程委派分别验收（AC-26、27）|
|B4 扩展与可靠性|B1–B3 实测|接通复杂任务动态规划，补真实模型、会议、创作验收和故障测试|
|P6 工程化|随各阶段推进|授权、审计、配额、监控与恢复贯穿每批交付，容量和备份恢复单独演练|
|P7 后期扩展|实测需求|按 [B4 回放](b4-acceptance.md) 先评估独立 Worker 池，再评估多用户部署、A2A 和插件市场|

[B1 任务清单](../tasks.md#b1)已完成一次性文本委派验证。B2 保留手动创建与流程编辑入口，已扩展到可重复执行的文本流程。[B3](b3-acceptance.md)已验证双 Worker 工程委派与合成求职，真实招聘平台限人工导入。

## 19. 风险、开放问题和后期演进

|风险/待决策|处理方式|
|---|---|
|Spring AI Agent 孵化 API 变化|P0 锁定版本，独立 adapter，版本升级跑契约测试|
|原生动态图类型与 DSL 不匹配|统一 JsonNode/NodeData 边界、Schema 校验，超出框架图能力时用平台 Step Scheduler|
|长期任务与框架 checkpoint 语义差异|明确外层任务持久化、内部 Agent 恢复与副作用幂等三条边界|
|Android 后台限制|本地显式操作/通知、真实设备测试，无法启动及时交给用户|
|招聘网站无开放合规自动接口|默认 mock/人工辅助/官方允许路径；自动执行取决于授权与条款|
|第三方 API 费用/限流/变更|Provider 版本、费率与配额、超时、mock、降级|
|模型质量不足|固定场景评测、反馈、换模型、人工复核|
|隐私与外部数据泄露|数据 scope、最小权限、可选本地推理、脱敏、审计、保留策略|
|多实例协调复杂度|单实例起步，实测后引入路由/事件系统；数据库是状态权威|
|上传大文件和 GPU 成本|对象存储、异步任务、分片、配额、按设备调度|

目标部署环境、真实手机 Android 版本、飞书应用类型、招聘平台允许的接入方式、第三方模型预算、身份提供者和最终开源许可尚未由用户指定；不构成 P0 的阻塞项，相关真实集成上线前必须确认。

## 附录 A. 参考资料（实现前核对锁定版本）

- Spring AI Agent 官方实验仓库（Apache-2.0）：https://github.com/spring-projects-experimental/spring-ai-agent
- 官方发布说明：https://spring.io/blog/2026/12/03/spring-ai-agent-announcement/
- Spring AI Agent 基础：https://docs.spring.io/spring-ai/reference/agents/foundations.html
- 图与执行：https://docs.spring.io/spring-ai/reference/agents/graph.html
- 子 Agent 与工具化：https://docs.spring.io/spring-ai/reference/agents/subagents.html
- Spring AI Agent 模式：https://docs.spring.io/spring-ai/reference/agents/patterns.html
- 协议：https://docs.spring.io/spring-ai/reference/agents/protocols.html
- FlowGram（Web 画布）：https://github.com/bytedance/flowgram.ai
- React Flow（可选轻量画布）：https://github.com/xyflow/xyflow
- Coze Studio（平台设计参考）：https://github.com/coze-dev/coze-studio

截至设计日期，Spring AI Agent 官方说明其处于孵化阶段，计划随 Spring AI 3.0 合并；计划可能变化。实际构建依赖、SDK、API 权限与第三方服务条款需另行验证。

## 附录 B. 统一交付原则

Task 是平台核心，Agent 是智能执行能力，Workflow/Team 是可组合策略，Capability/Device 是真实执行通道，Event 是持续运行的驱动力，Artifact 是用户可检查的最终成果。任何新业务插件应通过公开接口接入以上核心，无须修改主助手的业务代码。所有实际执行必须能说明：谁授权、为什么调用、调用了什么、结果是什么，以及失败后如何安全恢复。
