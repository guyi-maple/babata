# Babata

个人智能助手平台。见 [设计](docs/Degsion.md)、[任务进度](tasks.md) 和 [版本矩阵](docs/version-matrix.md)。

## 构建

使用 JDK 21、Maven 和可访问的 Docker daemon。在根目录执行 `mvn verify`。迁移测试会创建并关闭独立的 PostgreSQL 17 容器，无需先启动 Compose。

默认使用脚本模型。需要真实调用时，在本地安全设置 BABATA_MODEL_URL、BABATA_MODEL_KEY、BABATA_MODEL_NAME，再执行 `BABATA_LIVE_TEST=true mvn -pl agent -am test`。此操作会向配置的服务发送一条测试提示词，可能产生费用。

## 后端模块

| 模块 | 职责 |
| --- | --- |
| `task` | 任务、编排和设备执行。设备回执、图节点推进与任务检查点共用事务和锁顺序，保留各自的 Java 子包 |
| `conversation` | 会话、轮次和消息。通过智能体注册服务校验并固定发布版本 |
| `agent`、`model`、`capability`、`security` | 两个业务模块共用的智能体运行、模型、工具与鉴权能力，各自管理接口、实体和仓库 |
| `api`、`common`、`domain` | HTTP 通用处理、持久化基础设施与迁移、共享领域类型 |
| `application` | 组合启动，保留现有 Web 工作台和 CLI 入口 |

`task` 和 `conversation` 互不依赖。跨业务调用使用被调用方的 SDK Starter 或事件。新增 Maven 模块时，在 [ModuleLayout](application/src/test/java/cc/guyimaple/project/application/ModuleLayout.java) 登记职责。架构测试同时检查 POM 和实际类引用。

组合启动仍使用 `Application`。独立部署可以执行以下命令，两个进程分别使用自己的端口。示例沿用开发环境配置，部署时将配置路径换为外部文件。

```bash
mvn -pl task,conversation -am package
java -jar task/target/task-1.0-SNAPSHOT-exec.jar --spring.config.location=file:./application/src/main/resources/application.yml --server.port=8081
java -jar conversation/target/conversation-1.0-SNAPSHOT-exec.jar --spring.config.location=file:./application/src/main/resources/application.yml --server.port=8082
```

独立进程仍共享 PostgreSQL 中的账户、模型和智能体数据，以及同一套 Liquibase 迁移。两个进程需使用一致的 OIDC 设置和模型密钥。交互运行和短期幂等缓存保存在进程内，多实例部署时需将同一交互运行的取消、重试请求路由到原实例。

## 本地基础设施

从项目根目录执行以下命令。本地测试凭据直接配置在 `deploy/compose/compose.yaml` 中，启动和检查服务均无需 `.env` 文件。

```bash
cd deploy/compose
docker compose up -d --wait
./check.sh
```

检查脚本需要 Bash、curl（支持 AWS SigV4）、OpenSSL 和 Python 3。当前 Compose 发布 PostgreSQL 5432、MinIO 9000、Keycloak 18080 到所有网卡，开发配置仅适合受信任的本机环境。首次启动导入 babata 认证域。使用 `docker compose down` 停止服务并保留数据。

IDEA 运行 Application 时使用 JDK 21、application 模块，默认使用 application.yml 中的本地数据库配置。cli profile 单独使用 BABATA_MODEL_URL、BABATA_MODEL_NAME 和 BABATA_MODEL_KEY，仍需 test Agent 记录。命令行使用同一组内置只读工具，不创建工作台账户或授权记录。

## Web 工作台

先启动本地基础设施和 IDEA 中的 `Application`，确保 API 在 8080 端口运行。首次使用需在 Keycloak 的 `babata` 域创建普通用户并设置密码。使用 Node.js 24 和 pnpm 10.20.0，从项目根目录执行以下命令。

```bash
cd web-studio
pnpm install --frozen-lockfile
pnpm dev
```

打开 [Babata 工作台](http://127.0.0.1:5173/)。请使用 127.0.0.1，Keycloak 回调地址需要与浏览器来源一致。在 IDEA 里也可新建 npm 运行配置，选择 `web-studio/package.json`、包管理器 pnpm、命令 run 和脚本 dev。

- 登录使用 `babata-web` 授权码与 PKCE。令牌保存在内存中。刷新时按当前标签页的登录标记重新检查单点登录。
- Vite 将 `/api` 代理给 `http://127.0.0.1:8080`。如需调整，在前端运行配置中设置 `BABATA_API_URL`。认证地址可通过 `web-studio/.env.local` 中的 `VITE_OIDC_ISSUER` 修改，需与后端 issuer 一致。生产部署需将 `/api` 反向代理到后端，并关闭 SSE 响应缓冲。
- 在「模型管理」添加提供商，直接输入 API Key，保存后立即生效。提供商和模型均可点击「编辑」修改。在模型配置中填写模型 ID 后测试连接，调用真实模型可能计费。
- 可在「工具与授权」直接试用当前时间和网络搜索。进入「Agent 工作室」创建助手，选择模型、填写系统指令、按需勾选工具并发布。在「调试」中测试版本，或开始对话。会话顶部的 Token 按钮展示输入、输出和完成轮次，切换版本只影响新会话。

在 `web-studio` 下执行 `pnpm test` 运行事件流测试，`pnpm build` 执行类型检查并构建到 `dist/`。

### 任务与审批工作台

- 在「任务中心」选择已发布的 Agent，创建手动或定时任务。定时任务配置六字段 Cron 和 IANA 时区，任务详情显示下次触发时间。暂停只影响后续触发。选择历史运行可查看固定计划、分支、等待原因、已用与预留 Token、部分输出及对账结果。运行中可取消，符合条件的失败任务可创建后继运行。
- 需要模拟发布时，在「工具与授权」开通模拟发布并给 Agent 发布带 `mock.write@1` 的版本。新建任务时选择「审批后模拟发布」。在手机或桌面「审批中心」核对目标、正文、有效期及摘要，二次确认批准或拒绝。模拟发布不访问外部应用。
- 当前标签页按登录主体记住任务或运行标识和 SSE 序号，刷新、重登或断线后从服务器恢复。会话存储不保存令牌、输入正文或审批内容。通过编排接口创建的运行也可在任务中心查看。

### 隔离浏览器验收

在 `web-studio` 安装依赖和 Playwright Chromium 后，从仓库根目录运行以下命令。使用 JDK 21、Node 24 和支持 Testcontainers 的容器服务。

```sh
mvn -pl application -am test -Dtest=StudioE2eIT -Dsurefire.failIfNoSpecifiedTests=false
```

测试启动临时 PostgreSQL 17、Keycloak 26.4.7、隔离的 Spring Boot 实例和脚本模型。生成两个临时账户，使用真实 PKCE 登录。请保留本机 15173、18089、18999 端口。可用 `STUDIO_KEYCLOAK_IMAGE` 指向本地兼容镜像，以 `STUDIO_CHROMIUM` 指定浏览器可执行文件。模拟架构下首次启动 Keycloak 可能需要数分钟。重启与过期注入仅通过测试临时目录协调，不开放生产控制接口。截图保存在 `web-studio/test-results/`。常规 Maven 验证不自动启动浏览器。

### 手工环境浏览器冒烟测试

`pnpm exec playwright install chromium` 安装浏览器。`pnpm e2e` 会单独构建到 `dist-e2e/`，启动 15173 预览和 18999 模拟模型，并写入测试账户数据。运行前需准备独立的测试环境。

1. 在 18180 的测试 Keycloak 导入开发 realm，将回调和 Web Origin 端口改为 15173，创建 `studio` 用户，将其密码通过环境变量 `STUDIO_TEST_PASSWORD` 提供给 Playwright。
2. 在 18089 启动使用测试数据库的后端，设置 `BABATA_OIDC_ISSUER=http://127.0.0.1:18180/realms/babata` 和 `BABATA_MODEL_BASE_URLS=http://127.0.0.1:18999/v1`。按下文配置独立测试主密钥，测试脚本提交模拟 API Key。
3. 执行 `pnpm e2e`，可在 `test-results/` 查看登录、工作台、会话及手机布局截图。手工环境跳过依赖故障注入的任务场景，完整验收使用上面的 `StudioE2eIT`。

## 认证和授权

开发环境使用 http://127.0.0.1:18080 的 Keycloak，管理员为 admin，首次启动密码由 Compose 的 KC_BOOTSTRAP_ADMIN_PASSWORD 设置。已有数据库不会重新导入同名 realm。该配置仅适用于本机，正式部署需使用 HTTPS。未预置业务用户，可在 babata 域中创建。

- 前端客户端 babata-web 使用授权码与 PKCE S256，开发回调位于 http://127.0.0.1:5173/。API 只接受 Bearer 访问令牌，默认 audience 为 babata-api。
- 可通过 BABATA_OIDC_ISSUER、BABATA_OIDC_JWKS、BABATA_OIDC_AUDIENCE 修改配置。默认 issuer 为 http://127.0.0.1:18080/realms/babata。改变端口时需要同步调整 issuer。
- GET /api/v1/me 返回当前账户的 ownerId。未登录返回 401。服务端按 issuer 与 sub 绑定 Long 类型的账户 ID，不接受请求指定账户。
- 首次使用模型管理前，用 `openssl rand -base64 32` 生成一次主密钥，写入受限的外部 Spring 配置文件中的 `babata.models.encryption-key`。所有实例和重启后使用同一值，单独备份，勿提交到仓库或存入数据库。缺少主密钥时无法保存或解密 API Key。
- 时间查询与网络搜索免授权。其他只读授权按账户、作用域、资源、来源和数据范围精确匹配。默认需要审批，当前只允许显式 READ_ONLY 且未过期、未撤销、有余额的授权。工具实际接入见 CAP-01。

## HTTP 接口约定

所有业务接口位于 `/api/v1`，使用 `Authorization: Bearer <access_token>`。每次请求由服务端生成 `X-Request-Id`。REST 失败和 SSE 建连前的失败返回 JSON，例如缺少必填请求头时返回 HTTP 400。

```json
{
  "code": "BAD_REQUEST",
  "message": "Bad Request",
  "requestId": "2d728ad7-1343-4a60-b19a-b86f0789aead",
  "details": {"header": "Idempotency-Key"}
}
```

- 错误正文的 requestId 与响应头一致。前端可按 code 展示本地化提示。401 表示需要认证，403 表示无权操作，404 也用于隐藏其他账户的资源，409 表示版本、并发或幂等冲突，502 表示上游执行失败。同步会话发送失败时可通过 details.runId 关联运行记录。
- 分页接口使用 `?limit=20`，响应体是数组。有下一页时，将响应头 `X-Next-Cursor` 原样作为下次的 cursor 参数。limit 范围为 1 到 100。兼容 `?page=1&size=20`，两种写法不能混用。当前游标基于偏移量，列表变动后建议从首页刷新。
- 消息发送与工具调用必须提供 `Idempotency-Key`，运行记录保存在数据库。模型测试、Agent 调试和取消运行可选提供该头。后者按账户、操作和目标 ID 隔离，最多保留 1024 条记录，最长 10 分钟，仅在当前进程内有效。相同键在执行中或参数不一致时返回 409。完成后同键重试返回先前结果，流式重试只返回原终态。重启、过期或缓存淘汰后可能重新执行。
- 请求 SSE 时先检查 HTTP 状态及 Content-Type。流开启后只通过事件通知终态，客户端以 runId 和 sequence 区分运行与事件顺序。调试或会话运行取消成功返回 204，原事件流收到 run.cancelled。

## 持久任务与运行控制

默认启用后台调度。启动应用后会自动领取数据库中已到期的单步 Agent 任务，并可能产生模型调用费用。仅需创建或查看任务时，可设置 `BABATA_TASKS_ENABLED=false` 关闭当前实例的轮询。

使用已发布的 Agent 测试手动入队。所有请求需要 Bearer 令牌，POST 的请求体为 JSON。示例 ID 需替换为上一步实际返回的字符串。

|操作|请求|预期|
|---|---|---|
|创建|POST `/api/v1/tasks`，提交 `{"agentId":"101","objective":"生成摘要"}`|201，返回 `{"id":"201"}`，任务已启用|
|启动|POST `/api/v1/tasks/201/runs`，请求头 `Idempotency-Key: summary-1`，提交 `{"text":"会议内容"}`|202，返回 `{"runId":"301","statusUrl":"/api/v1/runs/301"}`|
|查看|GET `/api/v1/runs/301`|200，返回运行 ID、任务 ID 和 state，成功后 text 为最终回复|
|步骤|GET `/api/v1/runs/301/steps`|200，返回步骤状态、尝试次数、等待原因、重试时间和结果|
|取消|POST `/api/v1/runs/301/cancel`|204，排队时直接取消，执行中由 Worker 确认，已完成的运行保持原结果|

手动任务默认不重入，总截止时间为启动后一小时。每次新启动固定当时的 Agent 发布版本、模型策略、提供方版本和能力引用。手动幂等键按账户和任务隔离，文本保留原始空白。即使取消或服务重启，同键同输入仍返回原运行。同键异参、前次运行未结束时换键启动均返回 409。取消后用新键可创建下一次运行。

### 后台执行

每个实例串行处理单步 Agent 任务。默认每轮结束后等待 1000 毫秒（`babata.tasks.poll-ms`），租期 60 秒（`babata.tasks.lease-seconds`），每隔租期的三分之一续租。多实例共享 PostgreSQL，按优先级降序、到期时间和步骤 ID 升序领取，跳过已锁定的行。启动不依赖浏览器连接或用户令牌。模型策略或提供方版本变化、授权被撤销时，执行会失败。

领取事务提交后才调用 AgentRuntime。成功后可用 statusUrl 查询最终文本，步骤记录包含模型报告的 Token 用量。失败时仅记录脱敏原因。轮询期间可观察到 QUEUED、RUNNING 和终态，较快的任务可能直接返回终态。

只读内置工具支持租约过期后的接管重试。接管后旧线程不能续租或覆盖结果。已经发出的模型请求仍可能计费，租约不能保证外部调用只发生一次。工具轮次完成后，Spring AI 的恢复状态与工具调用序号一起写入 PostgreSQL。恢复会沿用已完成的轮次。模型流中途断开时，未确认文本只作进度展示，无法从某个 Token 位置续写。

### 重试、取消和预算

- 网络错误、超时、限流默认最多尝试 3 次（含首次）。退避上限从 1 秒开始逐次翻倍，最高 60 秒，实际等待时间在上限的 50% 到 100% 之间随机选取。重试保留原截止时间和余额。权限、配置、预算错误直接结束。未知副作用进入 `WAITING_EVENT`，原因是 `RECONCILE`，当前不会自动重发。
- 执行中取消由 Worker 定期检查并中断模型流。取消或失败后，可在步骤的 `partialText` 查看最近保存的未确认文本，最多 32000 个 Java 字符。运行的 `text` 只包含已确认结果。
- 新建手动或定时任务时，留空「每次运行 Token 上限」或省略 `tokenBudget` 即不限额，运行详情返回 `tokenBudget: null`。需要限制时传入 1 到 131072 的整数。旧任务已保存的预算保持不变，旧版未记录 131072 是手动填写还是自动填入。每轮请求以消息 UTF-8 长度、消息开销和生成上限预估用量。未指定模型输出上限时仅用 4096 估算，不向模型发送此上限。模型本身的上下文、输出限制与任务截止时间仍然生效。提供方报告的实际用量计入 `usedTokens`，没有报告的请求保留在 `reservedTokens`。这是调用前的估算，无法保证上游最终账单不超过估算。
- 以下参数对共享同一数据库的实例应保持一致。并发按有效租约计算。手动启动禁止重入，定时触发可显式允许多个运行排队。

|参数|默认值|含义|
|---|---:|---|
|`babata.tasks.global-limit`|5|集群活跃步骤数|
|`babata.tasks.owner-limit`|3|单账户活跃步骤数|
|`babata.tasks.model-limit`|2|单模型配置活跃步骤数|
|`babata.tasks.max-attempts`|3|单步最多尝试次数，允许 1 到 20|

### 里程碑三　Workflow 与 Supervisor

使用 `/api/v1` 下的 [编排接口](docs/run-control.openapi.yaml)。下例中 `101` 为 Agent ID，`202` 为发布响应的 id（版本主键），请换成当前账户实际值。示例 Agent 使用默认工具，发布前另需开通 `POST /capabilities/mock-write/enable`。

1. POST `/workflows` 提交下方定义。GET `/workflows/{id}` 返回草稿 body、修订号 version、已发布序号 published 和对应 taskId。修改时 PUT 原地址，仅提交 body，以 If-Match 携带 version。团队使用同样的 `/teams` 路径。
2. POST `/workflows/{id}/publish` 携带 If-Match，验证通过后追加不可变版本。GET `/workflows/{id}/versions/{revision}` 按发布序号查询。GET `/workflows` 与 GET `/teams` 支持游标分页。
3. POST `/workflows/{id}/runs` 携带 Idempotency-Key，正文为 `{"audioId":"meeting-1"}`。返回 202 和 runId。模拟转写仅处理输入标识，不访问真实录音。审批前核对 `/runs/{runId}/audit` 中的摘要原文、目标和 payloadHash，再按里程碑二的接口决策。同一运行最多一次模拟发布。
4. GET `/tasks/{taskId}/runs?limit=20&cursor=0` 分页读取当前账户的运行历史，按创建时间倒序返回。GET `/runs/{runId}/tree` 查看固定计划、各节点父节点、状态与尝试数。步骤和取消沿用任务接口。图中只重试可恢复的失败分支，禁止整图人工重试。

```json
{
  "name": "会议纪要",
  "schemaVersion": 1,
  "entry": "asr",
  "nodes": [
    {"id":"asr","type":"TOOL","ref":"asr.transcribe@1","input":{"audioId":"${input.audioId}"}},
    {"id":"summary","type":"AGENT","ref":"agent:101@202","input":{"transcriptId":"${steps.asr.output.artifactId}"}},
    {"id":"approve","type":"APPROVAL","input":{"draft":"${steps.summary.output}"}},
    {"id":"publish","type":"TOOL","ref":"mock.write@1","input":{"draft":"${steps.summary.output}"}}
  ],
  "edges": [
    {"from":"asr","to":"summary"},{"from":"summary","to":"approve"},
    {"from":"approve","to":"publish","when":"approved"}
  ],
  "policy":{"allow":["mock.write@1"],"target":"demo-box","maxSteps":20,"timeoutSeconds":3600}
}
```

- 工作流和团队的 `policy.tokenBudget` 指定所有分支共享的 Token 预算，省略时不限额，显式设置时范围为 1 到 131072。分支最终失败后停止派发，保留已完成的输出。
- `WAIT_EVENT` 使用 ref 指定 USER_INPUT 或 TASK_COMPLETED，input.correlation 取字符串路径。等待与审批放在分支外。审批与最终发布必须使用完全相同的 draft 路径。
- `CONDITION` 以 input.value 和 equals 做字符串比较，出边 when 分别为字符串 true、false。`PARALLEL` 可同时派发多个分支。分叉必须成对汇入 `JOIN`，输出为以直接前驱节点 ID 为键的 JSON 文本。未选路径标记为 CANCELLED，原因为 NOT_SELECTED。
- 团队草稿示例为 `{"name":"法务","schemaVersion":1,"members":[{"ref":"agent:101@202","keyword":"合同"}],"policy":{"allow":[],"maxDepth":1,"maxCalls":1,"maxParallel":1}}`。发布后 POST `/capabilities/teams/{id}/invoke`，携带 Idempotency-Key 和 `{"text":"审阅合同"}`。Supervisor 按候选顺序选择关键词命中的前 maxCalls 个成员，各自仅接收 text，不共享会话。P2 只允许一层委派。并行上限同时受调度器额度约束。
- 团队及本地模拟转写在发布时获得按版本隔离的只读授权，默认有效 24 小时、最多 100 次。转写和发布仍使用模拟服务。可运行 `mvn -pl application -am test '-Dtest=SecurityIntegrationTest#milestoneThree*' -Dsurefire.failIfNoSpecifiedTests=false` 验证以上行为。

### 里程碑二　可靠等待、审批和定时触发

以下路径相对 `/api/v1`。创建任务时可在原请求中添加 `options` 对象。单步计划可以设置一个前置条件，可同时配置定时器。

|用途|options 示例|行为|
|---|---|---|
|定时| `{"cron":"0 0 9 * * MON-FRI","timezone":"Asia/Shanghai","misfire":"ONCE"}` |Spring 六字段 Cron，定时输入使用 objective。超过 5 秒视为漏触发，默认 SKIP，ONCE 只补一次。reentry 默认 SKIP，ALLOW 允许重叠排队，执行仍受任务并发限制。|
|等待用户| `{"waitType":"USER_INPUT","correlation":"request-1"}` |POST `/signals`，正文 `{"correlation":"request-1"}`。每条信号只消费一次，允许提前提交。|
|等待成功| `{"waitType":"TASK_COMPLETED","correlation":"301"}` |同账户运行 301 成功后恢复。|
|模拟写入| `{"target":"demo-box","mode":"TIMEOUT"}` |先 POST `/capabilities/mock-write/enable`，再发布引用 `mock.write@1` 的 Agent。可选 SYNC（默认）、ASYNC、TIMEOUT、CANCEL。审批通过前调用次数为零。|

1. GET `/tasks?state=ACTIVE&limit=20` 或 `/approvals?status=PENDING&limit=20`，使用响应头 X-Next-Cursor 翻页。GET `/tasks/{id}` 读取 ETag，作为 If-Match 传给 POST `/tasks/{id}/pause` 或 `/tasks/{id}/activate`。恢复时跳过暂停期间的周期。
2. 运行进入 WAITING_USER 后，GET `/runs/{id}/audit` 核对原文、目标、授权和摘要。POST `/approvals/{id}/decision`，If-Match 传审批 version，正文为 `{"approved":true,"payloadHash":"原摘要"}`。过期、重放、摘要或版本冲突返回 409。批准后后台复核授权。TIMEOUT 先进入 WAITING_EVENT，再按调用号查询本地回执。审计中的 calls 记录实际模拟调用次数。
3. GET `/runs/{id}/events` 接收状态 SSE。终态或 25 秒后关闭，非终态重连时携带 Last-Event-ID。保留范围外返回 snapshot。POST `/runs/{id}/retry` 为无写入的失败任务创建唯一后继，按当前发布版本和新运行预算执行，保留原运行。自动重试仍沿用原预算。
4. JDK 21 和可用的 Testcontainers 环境下运行 `mvn -pl application -am test '-Dtest=SecurityIntegrationTest#milestoneTwo*' -Dsurefire.failIfNoSpecifiedTests=false`。测试只使用临时 PostgreSQL 和本地模拟服务。

### 里程碑一演示

使用 JDK 21、Maven 和可访问的容器服务，在仓库根目录运行 [演示脚本](scripts/demo-milestone-one.sh)。

```bash
./scripts/demo-milestone-one.sh
```

脚本使用临时 PostgreSQL 17、本地认证和模拟模型。客户端发起任务后断开，模型在工具返回后模拟一次 HTTP 503。脚本关闭第一个 Spring Boot 应用上下文，再在同一测试 JVM 内以新端口启动第二个实例。验收要求原 Run 在第 2 次尝试成功，结果为 `hello world`，工具请求和执行记录各一次，截止时间不变。测试不需要开发库或付费模型。

### 取消接口


[任务与运行控制 OpenAPI](docs/run-control.openapi.yaml) 定义了 `POST /api/v1/runs/{id}/cancel`。按下表传入原始字符串，浏览器不要将数字 ID 转成 JavaScript Number。两条路径都从登录身份解析账户，越权与不存在均返回 404。

|运行标识|处理方式|
|---|---|
|标准 UUID|由现有 AgentRuntime 取消活跃的调试或会话运行|
|无前导零的正 Long 十进制字符串|按账户和主键读取 task_run。排队、等待和退避中的运行直接取消，执行中标记 CANCEL_REQUESTED，重复请求保留当前状态|

204 表示请求已处理，不能据此推断外部操作已撤回。Liquibase 009 至 011 创建任务、执行记录、框架检查点和预算表。运行 `mvn -pl application -am verify`，集成测试会使用临时 PostgreSQL 验证空库、旧库升级、并发触发、跨实例重放、快照保护与账户隔离。

## P3 电脑接入与求职模拟

参阅[设备协议、状态表和演示步骤](docs/device/README.md)。仅使用本地模拟招聘站与合成简历。不要输入个人简历、密码或真实收件人信息。

在 Linux 上安装 Go 1.22.2 及以上版本、Node 24、工作台依赖和 Playwright Chromium。客户端需要活动且未锁定的登录会话、systemd-logind 及 Secret Service 系统凭据库。Linux 下缺少图形显示时自动使用无头 Chromium，也可加 `-headless` 强制启用。普通搜索和模拟发送保留配对与授权检查。人工接管需要从图形桌面终端启动，并且不能使用 `-headless`。按上述步骤启动工作台及后端后，从仓库根目录运行以下命令。

```bash
(cd web-studio && pnpm exec playwright install chromium)
cd clients/desktop-worker
go build .
./desktop-worker -server http://127.0.0.1:8080
```

在设备中心生成配对码，在终端依次输入设备名、配对码和 YES。已配对客户端重新启动时从系统凭据库刷新，使用 `-pair` 可重新配对。本机执行日志和模拟回执位于用户配置目录下的 `babata` 子目录。远程连接必须使用 HTTPS 和 WSS，反向代理需支持 Upgrade 并禁用敏感正文日志。

设备中心授权后，从「任务中心 → 求职模拟」开始搜索。默认只生成草稿。选择逐次审批时可核对模拟申请或回复，实际动作只发生在本机浏览器。需要确认的页面在本机处理，不能确认时可取消运行。

### 隔离验证

使用 JDK 21、Docker、Go、Node、已安装的工作台依赖和 Playwright 浏览器。从仓库根目录执行以下命令。自动化测试的 `-local-test` 仅限回环地址，使用临时凭据与无头浏览器。可用 `STUDIO_CHROMIUM` 指定 Chromium 可执行文件。

```bash
(cd clients/desktop-worker && go vet ./... && go test -race ./... && go build .)
export P3_WORKER="$PWD/clients/desktop-worker/desktop-worker"
mvn verify
mvn -pl application -am test -Dtest=StudioE2eIT -Dsurefire.failIfNoSpecifiedTests=false
(cd web-studio && npm test && node --test tests/device-browser.mjs && npm run build)
```

未设置 `P3_WORKER` 时会跳过依赖真实 Go 进程的测试。详细验收结果见 [P3 执行记录](tasks.md#p3-执行记录)。

## 模型和工具 API

以下接口均以 `/api/v1` 开头，使用当前账户的 Bearer 访问令牌。首次启动由 Liquibase 在空库中建表。实体主键由 Yitter 生成，数据库使用 BIGINT，接口用十进制字符串传递 ID，以免浏览器丢失精度。调试和会话的 runId 保留 UUID，持久任务的 runId 使用十进制字符串。

1. 按上文配置后端主密钥。提供商 API Key 使用 AES-256-GCM 加密入库，与账户和服务地址绑定，响应仅通过 `apiKeyConfigured` 标识是否已填写。历史别名不能转换成密钥，升级后需编辑原提供商补录。
2. `POST /model-providers` 提交 `{"name":"openai","baseUrl":"https://api.openai.com/v1","apiKey":"<API Key>"}`。默认允许 OpenAI 和 DeepSeek，BABATA_MODEL_BASE_URLS 可覆盖为逗号分隔的完整地址。只允许 HTTPS，回环地址可用 HTTP。
3. `POST /model-profiles` 提交 `{"providerId":"101","name":"assistant","modelName":"模型名称","timeoutSeconds":30}`。temperature 和 maxTokens 可省略。两个资源均可用 GET 列表查询。使用 `PUT /model-providers/{id}` 和 `PUT /model-profiles/{id}` 提交同结构的完整配置进行编辑。服务地址不变时，省略或留空 apiKey 会保留原密钥。
4. `POST /model-profiles/{id}/test` 会向已配置模型发送一次简短提示，可能产生费用。成功返回 `{"ok":true}`，失败返回统一的 502 错误，不回传模型内容或上游错误。
5. `GET /capabilities` 返回内置工具和有效授权。内置工具的 `grantId` 为空。所有 Agent 的新旧版本都自动获得两个工具，模型需支持工具调用。历史版本里的模拟天气引用在读取时忽略。
6. 使用上一步返回的工具 ID 调用 `POST /capabilities/{id}/invoke`，携带请求头 `Idempotency-Key: tool-001`，无需传 grantId。请求仍需登录。输入输出按账户保存，同键同参数重放已存结果，换参数返回 409。并发首次查询可能访问上游多次，只保存首个提交的结果。查询最新信息需换新键。

|工具|模型函数名|请求示例|行为|
|---|---|---|---|
|当前时间 `current.time@1`|`current_time`|`{"timezone":"Asia/Shanghai"}`|返回带时区偏移的日期时间、星期、时区及毫秒时间戳。传 `{}` 使用服务器时区。|
|网络搜索 `web.search@1`|`web_search`|`{"query":"上海博物馆 官网","limit":5}`|返回标题、来源链接和摘要，默认 5 条，可设 1 到 10 条。关键词最多 256 个字符。|

网络搜索使用必应公开搜索页面，无需密钥。服务器须可通过 HTTPS 访问 www.bing.com 和区域站点 cn.bing.com。仅向搜索服务发送关键词，不抓取结果链接。不要在查询中包含凭据或私人数据。搜索结果属于外部不可信内容。网络异常、验证页或页面结构变化可能导致接口返回 502。

## Agent 草稿、发布和调试

以下请求使用同一账户，路径以 `/api/v1` 开头。需要先创建模型配置。只使用默认工具时将 capabilityRefs 设为空数组。

| 操作 | 请求 | 请求体或条件 |
|---|---|---|
| 创建 | POST /agents | `{"name":"查询助手","kind":"CHAT_CLIENT","description":"时间与搜索演示"}` |
| 列表与详情 | GET /agents、GET /agents/{id} | 列表支持 page 和 size，详情返回当前修订号 version、currentVersionId、hasDraft |
| 保存草稿 | PUT /agents/{id}/draft | `{"modelProfileId":"102","instructions":"使用工具查询时间和公开资料，搜索时附上来源","capabilityRefs":[]}` |
| 查看草稿 | GET /agents/{id}/draft | 草稿不存在时返回 404 |
| 发布 | POST /agents/{id}/publish | 无请求体。返回不可变版本，清除已发布草稿 |
| 查看版本 | GET /agents/{id}/versions、GET /agents/{id}/versions/{versionId} | 列表按发布序号倒序，支持 page 和 size |
| 切换版本 | POST /agents/{id}/versions/{versionId}/activate | 无请求体。保留未发布草稿 |
| 调试 | POST /agents/{id}/test-runs | `{"text":"请搜索上海博物馆官网"}`。可另传 versionId 指定历史版本 |

保存、发布和切换需提交最近一次写操作或详情返回的 ETag，例如 `If-Match: "0"`。修订号随每次写操作递增，与发布序号 versionNo 分开。发生 409 后重新获取详情，核对修改再提交。首次发布后可从历史版本的 configuration 复制出新草稿。

调试接口同步调用已配置模型，可能产生费用，使用当前仍有效的工具授权。不会建立持久会话。测试套件使用本地模拟模型，执行 `mvn -pl application -am -Dtest=SecurityIntegrationTest#agentPublishingIsAtomicImmutableAndOwnerScoped -Dsurefire.failIfNoSpecifiedTests=false test` 可独立验证发布和调试流程。

## AgentRuntime 与流式调试

同步 `POST /api/v1/agents/{id}/test-runs` 返回 versionId、output、runId 和 usage。使用同一请求体调用流式接口，需提供已登录账户的访问令牌。两种模式都调用已配置模型，可能产生费用。

```bash
curl -N -X POST "http://127.0.0.1:8080/api/v1/agents/$AGENT_ID/test-runs/stream" \
  -H "Authorization: Bearer $ACCESS_TOKEN" \
  -H 'Content-Type: application/json' -H 'Accept: text/event-stream' \
  -d '{"text":"现在上海几点？"}'
```

每个 SSE 事件的 id 为本次运行内的 sequence，data 包含 runId、sequence、type、payload 和 usage。首个 run.started 携带运行 ID。message.delta 为文本预览，tool.started、tool.completed、tool.failed 只返回工具名。usage.updated 提供模型报告的累计 Token 统计。成功时以 run.completed 的完整文本为准。失败或取消分别以 run.failed 或 run.cancelled 结束。

```bash
curl -i -X POST "http://127.0.0.1:8080/api/v1/runs/$RUN_ID/cancel" \
  -H "Authorization: Bearer $ACCESS_TOKEN"
```

发起账户可以取消本进程中的活跃运行，成功返回 204，跨账户或已结束返回 404。调试默认限时 120 秒，订阅取消会请求停止模型。取消无法撤销已发生的工具调用或提供商费用。独立调试不会保存消息和用量。需要持久化时使用下方会话接口。当前不支持逐事件重放或恢复中断的推理。

## 持久会话

使用与 Agent 调试相同的 Bearer 令牌。创建会话时省略 agentVersionId 即绑定当时的已发布版本，之后发布或切换 Agent 版本不会影响已有会话。服务端从认证上下文确定账户。

| 请求 | 用途 |
|---|---|
| POST /api/v1/conversations | 请求体 `{"agentId":"103","title":"时间查询"}`。title 可选，也可传 agentVersionId 指定历史版本 |
| GET /api/v1/conversations | 按最近发送时间倒序列出自己的会话 |
| GET /api/v1/conversations/{id} | 读取标题、Agent 和绑定的版本 |
| POST /api/v1/conversations/{id}/messages | 发送 `{"text":"现在上海几点？"}`，返回本轮终态事件 |
| POST /api/v1/conversations/{id}/messages/stream | 同样的消息请求体，通过 SSE 返回增量和终态 |
| GET /api/v1/conversations/{id}/messages | 按 sequence 正序读取消息、运行状态和助手回复的用量 |
| GET /api/v1/conversations/{id}/usage | 汇总成功轮数和模型报告的输入、输出、总 Token 数 |

列表接口使用 page 和 size，默认第 1 页、每页 20 条，最多 100 条。每条新用户消息必须提供独立的 Idempotency-Key，长度不超过 128。网络重试沿用原键及内容，已结束的请求返回同一个终态，不重复调用模型。同一会话并发发送或复用键更改内容返回 409。重试已失败的推理需使用新键。

```bash
curl -N "http://127.0.0.1:8080/api/v1/conversations/$CONVERSATION_ID/messages/stream" \
  -H "Authorization: Bearer $ACCESS_TOKEN" \
  -H "Idempotency-Key: $MESSAGE_KEY" \
  -H 'Content-Type: application/json' \
  -d '{"text":"现在上海几点？"}'
```

会话发送会调用所选模型，可能产生费用。用量为成功轮次的模型报告值，不代表实际账单。失败、取消时保留用户消息及状态，不把增量文本当作助手回复。服务重启后仍能查询和使用已完成历史。异常退出留下的运行中记录，在创建时间满 150 秒后的下次发送时标记为中断。

## 手机与会议

参见 [Android 客户端](clients/android-worker/README.md)、[协议与恢复](docs/device/README.md#p4-手机会议) 和 [任务清单](tasks.md#p4-手机与会议)。运行数据库迁移 018 后启动工作台。使用「设备中心」配对并授权手机，再进入「会议纪要」。默认使用固定模拟转写、纪要和飞书回执。即使使用模拟模式，上传的文件仍会写入实际配置的私有桶。

|服务端配置|用途|
|---|---|
|`babata.audio.endpoint`、`babata.audio.bucket`|手机、浏览器、服务器均可访问的 S3 兼容 HTTPS 地址和预先创建的私有桶，桶名默认 babata|
|`babata.audio.access`、`babata.audio.secret`|限定该桶的服务端访问凭据，经密钥管理或环境注入|
|`babata.meeting.owner`|允许真实处理的单一平台账户 ID，默认不启用|
|`babata.meeting.asr`、`babata.meeting.asr-key`|转写服务 HTTPS 作业入口及可选 Bearer 凭据|
|`babata.meeting.chat`、`babata.meeting.model`、`babata.meeting.model-key`|完整 Chat Completions HTTPS 地址、模型标识和凭据，需支持 JSON 输出|
|`babata.meeting.app-id`、`babata.meeting.app-secret`、`babata.meeting.folders`|飞书自建应用及逗号分隔的允许目录 token，凭据仅存服务端|

ASR 接口按最多五分钟的窗口 POST `audio/wav`，使用资产 ID 与分段序号作为 Idempotency-Key。服务需支持同键去重，返回 `{"text":"原文","speaker":"可选"}` 或 `{"jobId":"作业标识"}`。异步作业轮询入口下的 `/{jobId}`，未完成时返回相同作业标识。超时后在会议页面重试，已有作业仅查询原状态。模型和转写服务需在真实运行前获得明确数据授权。

飞书采用[自建应用身份](https://open.feishu.cn/document/server-docs/authentication-management/access-token/tenant_access_token_internal)，需在允许目录具备[创建文档](https://open.feishu.cn/document/server-docs/docs/docs/docx-v1/document/create)、[写入正文](https://open.feishu.cn/document/server-docs/docs/docs/docx-v1/document-block-children/create)及读取文档的权限。部署时核实租户授权、频率限制、目录共享范围。审核通过才会开始发布，回执不明时先人工核查目录及文档数量，勿重复创建。平台删除操作不删除已发布文档或审批审计记录。

隔离演示使用前述 StudioE2eIT，额外启动临时 MinIO。浏览器测试模拟手机，经真实 WSS 领取任务，上传首片后重启服务，补传并在手机宽度下核对原文、送审和查看模拟回执。独立后端用例为 `SecurityIntegrationTest#meetingResumeReviewAndApprove` 和 `MeetingProviderTest`。

## P5 智能编排与创作

FlowGram 原生画布的保存、审批和持久运行见[后端接入说明](docs/flowgram.md)。

### 运行演示

在 Linux 安装 Python 3.11、带 libx264 的 FFmpeg 和 ffprobe。为后端和 Worker 准备同一私有目录，目录须持久化，禁止通过 Web 静态资源直接暴露。在仓库根目录执行以下命令。

```bash
export BABATA_CREATIVE_DIRECTORY="$HOME/.local/share/babata/creative"
install -d -m 700 "$BABATA_CREATIVE_DIRECTORY"
python3.11 -m venv /tmp/babata-creative
export P5_PYTHON=/tmp/babata-creative/bin/python
"$P5_PYTHON" -m pip install -r clients/creative/requirements.txt
"$P5_PYTHON" -B clients/creative/worker.py "$BABATA_CREATIVE_DIRECTORY" --demo
```

在后端启动环境也设置相同的 `BABATA_CREATIVE_DIRECTORY`，按前文启动后端和 Web Studio。未配置目录时创作步骤会失败。演示模式用提示词生成测试色卡，视频和模型均由本地工具实际制作。

1. 打开“工作流工作室”，输入新名称。默认图将 `concept` 的图片资产传入 `clip`。点击“校验并发布”，输入一段文字后点击“运行已发布版本”。
2. 在任务中心检查等待和完成状态，分别下载 PNG、3 秒 MP4 和质检报告。API 使用 `GET /api/v1/creative/{stepId}/asset` 和 `/qa`，仅已完成步骤的所属账户可下载。
3. 重开草稿，选中 clip，将能力切换到“浮雕 · Blender”。在高级 JSON 中可给该节点增加 `"targetHeightMm":160`，范围 1–500。应用并发布新版本。下载 GLB 和报告，检查实际高度、体积、法线、连通组件、非流形边、UV 和纹理。此模板制作带纹理的图片浮雕，未做打印认证。
4. 如需单独重做视频，创建单节点工作流，使用 `video.compose@1` 并将 `artifactId` 映射到 `${input.text}`。运行时传入已成功图片步骤的十进制 ID，即可复用原图。

真实 ComfyUI 使用同机 `127.0.0.1:8188`。将审核过的 API 格式工作流对象放在模板 JSON 的 `prompt` 字段，`positive` 和 `output` 分别填写正向文本节点和 SaveImage 节点的字符串 ID。用 `--template /绝对路径/模板.json` 替换 `--demo`。Worker 只替换正向节点的 `inputs.text`。首次投递保存 prompt ID，重启继续查 history。提交超时且未拿到 ID 时先在 ComfyUI 核对，避免重复提交。当前版本一个目录仅运行一个 Worker。

### 动态计划和团队

下面的请求路径相对 `/api/v1`。把 Agent 引用换成本账户已发布的定义和版本 ID。向 `POST /workflows` 提交以下草稿，使用创建响应中的 version 作为 If-Match 调用 `POST /workflows/{id}/publish`，再携带 Idempotency-Key 向 `POST /workflows/{id}/runs` 发送 `{"text":"设计一张蓝色海报并生成短片"}`。

```json
{
  "name": "创作计划",
  "schemaVersion": 1,
  "planner": "agent:101@202",
  "evaluator": "agent:102@203",
  "candidates": ["agent:103@204", "comfy.image@1", "video.compose@1", "blender.model@1"],
  "policy": {"tokenBudget": 32000, "timeoutSeconds": 900, "maxSteps": 20, "maxParallel": 2}
}
```

Planner 输出一个 JSON 对象，示例如下。每个视频或浮雕只引用本轮的一个图片前驱。静态图及动态计划均不允许调用用户传入的命令。

```json
{"steps":[
  {"stepId":"art","ref":"comfy.image@1","input":"蓝色海报","dependsOn":[],"deliverable":"PNG"},
  {"stepId":"film","ref":"video.compose@1","input":"制作短片","dependsOn":["art"],"deliverable":"MP4"}
]}
```

Evaluator 输出如 `{"decision":"PASS","reason":"已交付"}`。REPLAN 最多三次，每次递增运行计划版本并保留之前的步骤。USER_INPUT 等待用户在任务中心确认本轮结果，也可将运行树中的 confirmation 作为 correlation 提交给 `POST /signals`。FAIL 终止运行。总步骤限制包含规划、评估、等待和最终汇总。动态计划必须配置共享 Token 预算和总时限。

嵌套团队沿用 `/teams` 的草稿和发布接口。将成员 ref 设为 `team:子团队定义ID@子团队发布版本ID`，取自发布响应的 definitionId 和 id。父团队示例策略为 `{"maxDepth":2,"maxCalls":2,"maxParallel":1}`。示例允许一次子团队委派和一次叶子 Agent 调用。各层关键词都须命中，最多四层，父层深度须大于子层，父层的并发、预算和时限不能超过子层上限。每层使用各自的版本授权。

### 回归

```bash
(cd clients/creative && "$P5_PYTHON" -B -m unittest)
(cd web-studio && npm test && npm run build)
mvn -pl application -am test '-Dtest=DynamicPlanTest,SecurityIntegrationTest#dynamicReplan+plannerConfirmation+nestedTeam+creativeWorkflow' -Dsurefire.failIfNoSpecifiedTests=false
```

设置 P5_PYTHON 时，创作集成测试会启动独立进程生成图片和视频。省略时使用测试清单。浏览器回归沿用 StudioE2eIT。创作与模拟转写使用不同版本授权，暂不支持放入同一张图。
