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
| `task-sdk-starter` | 提案、决定及任务卡契约。组合应用使用本地服务，独立会话进程使用 HTTP 客户端 |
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

独立进程仍共享 PostgreSQL 中的账户、模型和智能体数据，以及同一套 Liquibase 基线。两个进程需使用一致的 OIDC 设置和模型密钥。交互运行和短期幂等缓存保存在进程内，多实例部署时需将同一交互运行的取消、重试请求路由到原实例。

## 数据库初始化

以 PostgreSQL 17 空库启动任一后端服务，Liquibase 通过 [主清单](common/src/main/resources/db/changelog/db.changelog-master.yaml) 先执行 [001-baseline.sql](common/src/main/resources/db/changelog/changes/001-baseline.sql)。它创建 40 张应用表和对应的约束、索引、函数与触发器，只插入调度互斥行 `scheduler_gate.id = 1`。随后执行 002-configuration 和 003-archive-source，应用表总数为 41。另有两张 Liquibase 管理表。重复启动保留已有数据。

本次开发期重建以 `001-baseline` 为新起点，原 001–033 的库不能直接升级。请为新部署使用空库，勿只清除 Liquibase 历史。若需要保留旧数据，按 [G7 切换说明](docs/g7-cutover.md) 在隔离副本按账户导入只读任务历史。切换前可用独立数据库验证，回退时恢复匹配版本的服务和数据库。初始化脚本不含清库操作。

运行 `mvn clean verify` 验证空库建表、重复启动、实体映射及调度行为，再运行 `python3 scripts/check-core-package.py` 检查构建产物。后续变更从新基线追加，避免改动已使用的变更集。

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
- 在「模型连接器」点击「添加连接器」，填写名称、服务地址、API Key 和模型 ID，一次保存。测试连接会调用真实模型，可能计费。Agent 工作室只允许选择已启用且配置好密钥的实例。
- 在 Babata 对话中描述目标。需要专业助手时，进入「Agent 工作室」创建助手，选择模型、填写系统指令并发布。在「调试」中测试版本，或开始对话。会话顶部的 Token 按钮展示输入、输出和完成轮次，切换版本只影响新会话。
- 对话和工作室调试回复支持 Markdown 表格、任务列表和数学公式。行内公式可写成 `$x^2$` 或 `\(x^2\)`，独立公式使用 `$$` 或 `\[ … \]` 包围。
- 在代码围栏后标注语言（如 `java`、`python`、`ts`）启用对应语法高亮。点击「复制」可复制原始代码。标注 `mermaid` 可渲染流程图和时序图等，点击「查看源码」切换视图。图表渲染失败时自动显示源码。

在 `web-studio` 下执行 `pnpm test` 运行前端单元测试，`pnpm build` 执行类型检查并构建到 `dist/`。

### 通用任务与交付

- 从 Babata 对话或「任务中心 → 配置提案」核对已发布内容与草稿。先查看影响和隔离试运行，再决定是否发布。发布会停用旧绑定，新版本需要另行授权执行绑定。
- 在任一 Babata 会话按任务编号提出修订，核对原要求、生效范围和待补项。在任务详情选择「在新对话中管理」可预填任务编号，由用户编辑后发送。在任务中心按编号或目标查找任务，查看规格、历史、进度和最近十条回执。运行详情提供审批、调用与交付入口。
- 「任务中心 → 按能力执行」按本人目录搜索版本。默认工具可直接预览，其他能力首次发布可显式授予一次额度。输入按 Schema 生成，复杂字段填写 JSON。预览后核对目标、风险、权限、参数和截止时间，再确认本次调用。记下调用编号，后续可在同一入口查回执。仅收到受理编号时不要重复提交。
- 结果按字段或表格展示，未知格式保留为文本。只有绝对 HTTPS 链接可主动打开。附件通过固定的同源接口下载，提供大小或 SHA-256 时会核验后保存。部署时先升级任务服务再更新工作台。回退时先恢复旧工作台，再回退服务。保留旧文件下载接口和 v1 草稿，无需变更数据库。
- 在 `web-studio` 运行 `npm test`、`npm run build` 和 `npm run test:workbench`。最后一项需要本机有 Playwright Chromium，使用独立临时构建、模拟身份和接口。

### 任务与审批工作台

- 在「任务中心」选择已发布的 Agent，创建手动或定时任务。定时任务配置六字段 Cron 和 IANA 时区，任务详情显示下次触发时间。暂停只影响后续触发。选择历史运行可查看固定计划、分支、等待原因、已用与预留 Token、部分输出及对账结果。运行中可取消，符合条件的失败任务可创建后继运行。
- 审批中心按运行展示已登记的目标、摘要和状态。原有模拟写入入口仅用于集成测试。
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
- 首次使用模型连接器前，用 `openssl rand -base64 32` 生成一次主密钥，写入受限的外部 Spring 配置文件中的 `babata.models.encryption-key`。所有实例和重启后使用同一值，单独备份，勿提交到仓库或存入数据库。从仓库根目录启动时，可使用已被 Git 忽略的 `config/application.properties`，设置 `babata.models.encryption-key=<Base64 主密钥>` 并限制文件仅本人可读写。已有密文时必须恢复原主密钥。缺少主密钥时保存 API Key 返回 503 和 `MODEL_ENCRYPTION_KEY_MISSING`。
- 内置 Agent 自动获得内置工具和本人在线设备上报的普通工具。设备操作的结果会返回给模型。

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

## Agent 连接器

「Agent 工作室」负责编辑、调试和发布内置助手。每个发布版本自动创建一个连接器，切换当前版本只改变新会话的默认选择。已有会话和显式绑定的任务保留原目标。也可在「Agent 连接器」手动固定历史版本，或选择在线电脑上的 [本地 ACP 工具](docs/device/README.md#本地-acp-agent)。

- GET `/api/v1/connectors/agents` 分页返回实例。新建会话时从 `available=true` 的实例中选择。历史自动实例仍可用于原会话。
- POST `/api/v1/connectors/agents` 接受 `{"name":"会议助手","implementation":"builtin","agentVersionId":"202"}` 或 `{"name":"本机助手","implementation":"local-acp","deviceConnectorId":"301","toolId":"coding"}`。
- PUT `/api/v1/connectors/agents/401` 提交 `{"enabled":false}` 停止接受新调用。更换目标需新建实例。
- 会话和手动任务使用 `agentConnectorId`，工作流和团队使用 `agent-connector:401@1`。旧版 `agentId` 与 `agent:101@202` 仍可使用。旧版手动任务在每次触发时选择当前发布版本。
- 本地 ACP 需要服务进程接入设备网关。建议使用一体化应用，独立会话服务无法直接调用其他进程中的设备连接。本地工具没有可核验的模型 Token 用量，不能配置 Token 预算。

## B1 通过 Babata 委派一次文本任务

1. 在模型连接器配置可用模型，发布至少一个内置 Agent。填写能说明其用途的名称与简介，例如“会议摘要助手”。
2. 进入新对话，选择内置版本，点击「设为 Babata」。该账户之后的新对话默认进入 Babata，仍可从下拉框显式选择其他助手。配置只影响新会话。
3. 发送“请让摘要助手整理会议纪要”，补充原文，核对提案中的助手和完整输入。点击「确认执行」创建一个任务与首轮运行，也可以拒绝。B1 仅委派内置文本任务，规划和执行都不挂载设备、外部工具或 ACP。
4. 在原对话查看结果，或进入「查看运行与成果」。刷新后按登录主体恢复当前会话。询问“最近委派的任务进度如何”可查询最近十个委派的首轮状态。

独立部署时，给两端配置相同的 `babata.task-sdk.secret`，会话服务配置 `babata.task-sdk.url` 指向任务服务根地址，例如 `http://127.0.0.1:8081`。跨主机使用 HTTPS。SDK 转发当前用户 JWT，预检另验服务凭据，缺少服务凭据时禁用远程提案写入。网关将 `/api/v1/conversations/**` 路由给会话服务，将 `/api/v1/delegations/**`、数字运行号和任务接口路由给任务服务。组合应用无需配置服务密钥。

|已登录接口|行为|
|---|---|
|GET /api/v1/conversations/babata|读取当前账户的默认连接器|
|POST /api/v1/conversations/babata/{connectorId}|绑定可用内置版本|
|POST /api/v1/conversations|省略 Agent 引用时使用 Babata，尚未配置时返回 409|
|GET /api/v1/delegations/{id}|使用助手消息中的 proposalId 读取任务卡|
|POST /api/v1/delegations/{id}/decision|提交卡片的 revision、digest 和布尔值 approved。相同决定重放返回原回执，冲突返回 409|
|GET /api/v1/delegations/recent|只读查询本账户近期委派|

真实模型验收使用隔离数据库和合成会议数据。设置 BABATA_MODEL_URL、BABATA_MODEL_NAME、BABATA_MODEL_KEY 环境变量，或在根目录 `.env` 中按行提供同名配置，环境变量优先。执行 `python3 scripts/verify-b1-live.py` 会向配置的模型发起真实请求，可能计费。普通构建不读取该文件。

### 提案与能力检索

|请求|行为|
|---|---|
|`GET /api/v1/capabilities/search?q=codex&limit=10`|在本人候选的名称、用途、类型、引用、设备名和工具标识中匹配关键词，忽略大小写。q 可省略，最多 128 字符；limit 默认 10，允许 1–50。优先返回可用项，再按名称精确匹配与稳定引用排序|
|`GET /api/v1/task-proposals/{id}`|查询本人的当前提案修订、来源、正文、摘要与可选回执。无权访问或不存在返回 404|

目录按认证账户汇总内置工具、扩展 Provider、模型依赖、已发布 Agent、设备工具、本地 ACP、团队和工作流。自动 Agent 连接器只展示当前发布版本，手动绑定可保留指定历史版本。Babata 通过任务 SDK 调用 `POST /api/v1/delegations/discover`，以 `{"goal":"本轮目标"}` 获取最多 20 个候选。返回的说明与模式仅供规划，不能用于确认调用。

#### 通过能力网关调用

以下请求均需登录，路径前缀为 `/api/v1/capabilities`。默认只读工具 `current.time@1`、`web.search@1` 标为 `DEFAULT`，所有 Agent 均可使用，无需发布或扣减发布额度。仍需使用当前账户返回的绑定指纹，其他账户不能读取任务和回执。默认工具跳过第 2 步。接口定义见 [OpenAPI](docs/run-control.openapi.yaml)。

1. 从 `GET /search` 原样复制 `ref` 和 `binding`。前者标识来源实例与接口版本，后者固定账户、实际目标、模式、策略及连接代次。来源状态 `AVAILABLE` 仅表示本地检查通过。`OFFLINE`、`DISABLED`、`MISSING_PERMISSION`、`MISSING_CREDENTIAL`、`TOOL_MISSING` 分别表示离线、停用、缺权限、缺凭据、绑定工具已撤下。撤下的独立实例不再返回。模型只作依赖，原生画布 v2 在此标为 `UNSUPPORTED_SCHEMA`，继续使用原执行器。
2. 对需要发布的能力，`GET /publications` 查看本人发布记录。首次 `POST /publications` 提交 `{"ref":"<扩展完整引用>","binding":"<指纹>","revision":0,"enabled":true,"quota":3}`。此后修改须使用最新 revision，停用传 enabled=false。每次变更废止旧审批并请求取消旧版本的本地运行。quota 为本次发布允许的调用次数，范围 1–10000，覆盖原额度。来源另行授权，原分类接口保留各自的权限规则。
3. `POST /calls` 带 `Idempotency-Key` 和 `{"ref":"current.time@1","binding":"<指纹>","input":{"timezone":"UTC"}}`。用户核对输入、目标与风险后，在十分钟内向 `POST /calls/{id}/decision` 发送 `{"approved":true,"digest":"<原摘要>"}`。拒绝传 false。显式发布的能力审批通过后预留一次额度，含结果不明的尝试。同键同参重放已有记录，改参、额度耗尽或授权失效返回 409。参数不符返回 400，无本人记录返回 404。
4. `GET /calls/{id}` 查询结果。异步受理返回 externalId 或 runId。支持取消时用 `POST /calls/{id}/cancel`，以实际回执为准。投递中断进入 `UNKNOWN_EFFECT`，只按原操作键或外部号对账。来源不支持查询或授权已失效时人工核对，不能直接换键重试。未报告费用标为 UNKNOWN。

扩展在任务进程注册可信 `CapabilityProvider` Bean，声明唯一的提供方、资源标识、代码与版本。visibleTo 和 authorized 默认拒绝。资源标识、说明及 Schema 只能包含可公开的元数据，凭据在适配器内部解析。资产字段按方向声明引用数组，每项提供 ref、mediaType、bytes，网关检查声明，提供方还须校验账户归属与实际文件。异步来源实现 start 和 query，支持取消时实现 cancel。来源必须遵守调用 deadline，复用 operationKey，并在实际操作前检查资源许可。变更契约或替换实例须更新版本或资源标识。

任务内部使用 `TaskProposalService`。draft 接收可信来源和 ProposalContent，修订从 1 开始，revise 指定预期修订。待澄清字段填入 missing。完整草稿须有验收标准、执行引用和触发方式（IMMEDIATE、MANUAL、CRON 或 EVENT）。保存提案不会注册触发器。recordSubmission 须在任务创建事务中调用，成功后提案冻结。没有面向客户端的来源或回执写接口。

运行专项回归（JDK 21 和 Docker）：

```bash
mvn -pl application -am test '-Dtest=SecurityIntegrationTest#planning*+babata*,TaskMigrationTest,ArchitectureTest,SourceLayoutTest' -Dsurefire.failIfNoSpecifiedTests=false
```

## B2 对话创建持续任务

1. 配置 Babata 和已发布的内置文本助手。发送“每天上海时间九点，先让整理助手整理以下测试数据，再让摘要助手汇总”，附上测试文本。核对任务卡中的执行顺序、输入、预算、时区和触发策略，确认后可关闭网页。
2. 定时任务等待首个到期点。任务中心显示下次执行时间、运行历史和每轮成果。每轮使用确认时的输入，后续节点读取上一步输出。文本流程不会自动从外部站点拉取新数据。
3. 在另一会话按任务编号、目标关键词或状态询问历史，或要求“改为每天下午三点”“暂停”“恢复”“取消指定运行”“结束”。同名时补充编号。变更需确认，旧版本冲突时重新核对。暂停保留在途工作，恢复按 SKIP 跳过或 ONCE 最多补一轮。结束会关闭触发并请求取消所有在途运行，未决操作仍须对账。
4. 在工作流工作室打开带提案编号的定义，可用 FlowGram 编辑并发布。发布后在 Babata 对话中要求该任务采用最新流程，核对图和预算后确认。原有运行保留原版本。

|入口|行为|
|---|---|
|`POST /api/v1/delegations/manage`|受信会话 SDK 调用。HISTORY 查询最近十次修订和运行。REVISE、PAUSE、RESUME、STOP、RESCHEDULE、REBIND、CANCEL_RUN 生成变更提案，沿用决定接口|
|`POST /api/v1/tasks/{id}/events`|使用账户令牌、`Idempotency-Key` 消息编号和 `{"event":"ready"}`，仅匹配已绑定事件名的任务。重复投递返回同一运行。唤醒等待步骤仍使用 `POST /api/v1/signals`|
|`PUT /api/v1/tasks/{id}/authorization`|用 If-Match 任务版本确认可选 namespace（默认 default）、preferences 字符串映射、operation、target、payload、quota 和 expiresAt（UTC 时间）。同一任务同时保留一项生效范围，更新替换原授权|
|`DELETE /api/v1/tasks/{id}/authorization`|用 If-Match 撤销当前授权|
|`GET /api/v1/tasks/{id}/progress?key=业务键`|查询偏好、余额、游标和回执。外部调用预占和对账仅供任务模块内部适配器使用|

持续文本流程和直接能力委派的详情包含 `spec`。例如在另一会话提出“把摘要改成表格，最多运行三次，保留进度”。对话服务用 `REVISE` 生成提案，用户核对新旧要求并确认。示例增量如下。

```json
{"patch":{"constraints":{"language":"zh"},"delivery":{"format":"表格"},"acceptance":["列出来源"],"stop":{"maxRuns":3}},"cursorMode":"KEEP"}
```

- 创建时使用 `requirements`。约束和交付按字段合并，用 null 删除字段。验收数组和停止条件整组替换，空停止对象解除上限。累计次数含已启动的失败和取消轮次，达到上限后任务自动完成，最后一轮继续交付。文本要求交给文本执行器，结构化能力保留原授权输入，交付描述不会创建外发权限。
- 修订仅影响未来运行，原有外部写入授权失效。KEEP 沿用当前进度，RESET 切换任务游标世代，不删除回执。修改对象键语义时另行确认新命名空间的授权。旧请求只按原空间和原键对账。
- 内部适配器可通过 `TaskProgress.settleAsset` 登记来源步骤、SHA-256 和最多 1 MiB 的内容。用 `GET /api/v1/tasks/{id}/progress/asset?namespace=default&key=业务键` 下载。确认满 30 天后可用同参数向 `/progress/result` 发 DELETE 清理内容和引用，保留审计摘要和去重凭证。
- 升级复用基线 JSONB 和业务键，无 DDL。回退前暂停带新规格的活动任务，备份任务、进度和回执，等待在途运行并核对未决操作。会话和任务服务一起回退。旧版不能识别停止上限、命名空间或新游标，保持这些任务暂停，禁止用旧版重新派发。

执行专项回归需要 JDK 21、Docker 和 PostgreSQL 17 测试镜像。

```bash
mvn -pl application -am test '-Dtest=SecurityIntegrationTest#g4*+b2*+babata*,TaskMigrationTest,ArchitectureTest,SourceLayoutTest' -Dsurefire.failIfNoSpecifiedTests=false
```

## 按需配置与授权

用户通过 `/api/v1/configurations` 操作，Babata 通过会话 SDK 的 `configuration` 动作建议配置。两者使用相同的预检、版本和绑定规则。优先复用现有发布版本，单次组合继续走任务提案。需要长期复用时才保存配置。

|类型|草稿 body 和边界|
|---|---|
|SKILL|`text` 为最多 15000 字符的纯文本。发布后返回 `release`，可由 Agent 引用，不安装依赖或执行代码|
|AGENT|`instructions` 最多 16000 字符、`model` 为 `model:连接器编号@修订编号`，可附 `skill` 引用。绑定时固定模型和技能文本，不授予其他工具权限|
|WORKFLOW|`steps` 为 1–20 个 `agent-connector:编号@1` 内置文本助手，`tokenBudget` 为 1–131072。复杂图仍使用工作流编辑器|
|CONNECTOR|`implementation` 仅支持 builtin 和 local-acp，`source` 引用本人已启用的原始 Agent 连接器。派生不替换设备、工具或版本。模型凭据和设备配对继续使用专用入口|

**用户直接配置**　带用户令牌和不同的 `Idempotency-Key` 向 `POST /api/v1/configurations` 提交下列 JSON，每次提交一行。新建时 `expected` 为 0，其余操作使用最新事件的 `revision`。同键同内容重放原回执，同键不同内容返回 409。版本不匹配时返回 `status=CONFLICT` 和差异，不修改状态。

```json
{"kind":"SKILL","name":"引用格式","operation":"DRAFT","expected":0,"body":{"text":"标注引用来源。"}}
{"kind":"SKILL","name":"引用格式","operation":"CHECK","expected":1}
{"kind":"SKILL","name":"引用格式","operation":"TRIAL","expected":1}
{"kind":"SKILL","name":"引用格式","operation":"PUBLISH","expected":1}
```

- `DRAFT` 提交完整正文。已有相同发布内容和依赖时返回 `REUSE`。合法草稿缺实现、凭据或可用依赖时返回 `state.check.status=BLOCKED`，接入后重新草拟。不要把密钥放入指令或对话。
- `CHECK` 返回前后内容及受影响的配置、任务或工作流。只读检查不推进修订。`TRIAL` 采用相同预检，在本地模拟文本传递或检查固定引用，不请求模型、联网派发或产生真实计费结果。
- `PUBLISH` 生成不可变配置引用，替换时关闭原执行绑定。对可执行配置另行提交 `BIND`，通过原有服务生成具体实例并从账户目录重新解析 `ref`。配置操作不会启动运行，使用新版本仍走原委派确认及外部操作审批。
- `DISABLE` 停用发布内容并关闭绑定。`REVOKE` 撤销单次许可和当前执行绑定。停用工作流沿用结束任务语义，停用连接器会阻止后续调用。已经复制到 Agent 快照中的技能文本不被改写。`ROLLBACK` 附历史发布修订号 `rollbackTo`，重检旧正文并追加新发布版本，不恢复执行绑定或许可。
- `GET /api/v1/configurations` 查询当前状态，`GET /api/v1/configurations/{kind}/{name}/history` 按修订倒序查看来源、时间和历史内容。权限以当前账户和实际目录状态为准，历史引用只用于核对。

**Babata 代配置**　助手可查询 `LIST`、保存草稿、检查和试运行。用户核对草稿后，可在本人配置入口提交以下命令，授权助手发布指定修订。该例中许可事件把修订推进至 2，助手以 `expected=2` 提交 PUBLISH。绑定、停用、回退分别签发一次许可，回退许可还要固定 `rollbackTo`。任何后续变更都会消耗或清除原许可。助手不能自批，也不能通过任务线程签发许可。

```json
{"kind":"SKILL","name":"引用格式","operation":"AUTHORIZE","expected":1,"permit":"PUBLISH"}
```

**升级和回退**　备份数据库并同步升级任务服务和会话 SDK。Liquibase 在基线后追加 [002-configuration.sql](common/src/main/resources/db/changelog/changes/002-configuration.sql)，新增配置事件表和连接器来源、退役标志。回退前停止配置写入与派发，核对新建实例、撤权记录和在途运行，保留新库备份。旧版不识别退役标志，应恢复升级前数据库与匹配服务，在恢复派发前重新核对并落实升级后发生的撤权。勿单独删除变更记录。

## 指定电脑

**工程委派**　桌面 Worker 需选装 `-tags engineering`，再按[设备接入指南](docs/device/README.md#codex-单文件工程委派)配置工具和本地许可，再让 Babata 将指定文件的修改和验收交给指定电脑。提案显示设备名、编号、工具和连接器。确认后仅投递一次，Codex 提供候选文件，本机验收通过后才替换。通用 ACP 不能由能力名推断写权限。无本地许可时 Codex 只分析，断线使用原设备的 `-reconcile` 核对。

## 从对话创建能力任务

Babata 先按目标检索当前账户目录。缺少条件时澄清，配置建议只说明缺口，不授予权限。内置工具默认可用，外部扩展需先[通过能力网关发布](#通过能力网关调用)。同名实例按完整引用区分，提案冻结输入、目标指纹、触发条件及发布修订。版本变化后需重新提案。

- 普通问答、配置建议、澄清与未确认提案均不创建活动任务。模型不能确认提案。确认或拒绝绑定具体修订与摘要，重复决定返回原回执。
- `propose` 使用候选 ref、objective、符合输入 Schema 的 input 和 trigger。即时任务只提交一次，重复触发只允许只读能力。支持 MANUAL、CRON（六字段及明确的 IANA 时区）、EVENT（明确事件名），仅显式发布的能力按实际投递扣减额度。每个事件携带稳定的 Idempotency-Key，同键重放只返回原运行号。
- 已发布团队与工作流支持单次提案，沿用各自的节点权限和审批。文本助手仍支持顺序组合，设备操作须明确目标，平台确认不能替代设备本机许可。
- 对话可以按名称或编号查询与变更任务。分离部署沿用任务 SDK、用户身份及服务凭据。旧来源的历史记录通过 `GET /api/v1/tasks/{id}/archive` 只读查询。见[切换、验收与回退](docs/g7-cutover.md)。

## 持久任务与运行控制

默认启用后台调度。启动应用后会自动领取数据库中已到期的单步 Agent 和流程任务，并可能产生模型调用费用。仅需创建或查看任务时，可设置 `BABATA_TASKS_ENABLED=false` 关闭当前实例的轮询。

使用已发布的 Agent 测试手动入队。所有请求需要 Bearer 令牌，POST 的请求体为 JSON。示例 ID 需替换为上一步实际返回的字符串。

|操作|请求|预期|
|---|---|---|
|创建|POST `/api/v1/tasks`，提交 `{"agentConnectorId":"401","objective":"生成摘要"}`|201，返回 `{"id":"201"}`，任务已启用|
|启动|POST `/api/v1/tasks/201/runs`，请求头 `Idempotency-Key: summary-1`，提交 `{"text":"会议内容"}`|202，返回 `{"runId":"301","statusUrl":"/api/v1/runs/301"}`|
|查看|GET `/api/v1/runs/301`|200，返回运行 ID、任务 ID 和 state，成功后 text 为最终回复|
|步骤|GET `/api/v1/runs/301/steps`|200，返回步骤状态、尝试次数、等待原因、重试时间和结果|
|取消|POST `/api/v1/runs/301/cancel`|204，排队时直接取消，执行中由 Worker 确认，已完成的运行保持原结果|

手动任务默认不重入，总截止时间为启动后一小时。每次新启动固定所选执行目标，内置 Agent 另记录模型配置与能力引用。手动幂等键按账户和任务隔离，文本保留原始空白。即使取消或服务重启，同键同输入仍返回原运行。同键异参、前次运行未结束时换键启动均返回 409。取消后用新键可创建下一次运行。

### 后台执行

每个实例串行处理单步 Agent 任务。默认每轮结束后等待 1000 毫秒（`babata.tasks.poll-ms`），租期 60 秒（`babata.tasks.lease-seconds`），每隔租期的三分之一续租。多实例共享 PostgreSQL，按优先级降序、到期时间和步骤 ID 升序领取，跳过已锁定的行。启动不依赖浏览器连接或用户令牌。模型策略或提供方版本变化时，执行会失败。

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
|`babata.tasks.model-limit`|2|单模型连接器活跃步骤数|
|`babata.tasks.max-attempts`|3|单步最多尝试次数，允许 1 到 20|

### 里程碑三　Workflow 与 Supervisor

下方模拟转写与写入示例仅适用于集成测试，生产不加载测试处理器。

使用 `/api/v1` 下的 [编排接口](docs/run-control.openapi.yaml)。下例中 `101` 为 Agent ID，`202` 为发布响应的 id（版本主键），请换成当前账户实际值。示例 Agent 使用默认工具。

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
    {"id":"summary","type":"AGENT","ref":"agent-connector:401@1","input":{"transcriptId":"${steps.asr.output.artifactId}"}},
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
- 团队草稿示例为 `{"name":"法务","schemaVersion":1,"members":[{"ref":"agent-connector:401@1","keyword":"合同"}],"policy":{"allow":[],"maxDepth":1,"maxCalls":1,"maxParallel":1}}`。发布后 POST `/capabilities/teams/{id}/invoke`，携带 Idempotency-Key 和 `{"text":"审阅合同"}`。Supervisor 按候选顺序选择关键词命中的前 maxCalls 个成员，各自仅接收 text，不共享会话。P2 只允许一层委派。并行上限同时受调度器额度约束。
- 团队及本地模拟转写在发布时获得按版本隔离的只读授权，默认有效 24 小时、最多 100 次。转写和发布仍使用模拟服务。可运行 `mvn -pl application -am test '-Dtest=SecurityIntegrationTest#milestoneThree*' -Dsurefire.failIfNoSpecifiedTests=false` 验证以上行为。

### 里程碑二　可靠等待、审批和定时触发

以下路径相对 `/api/v1`。创建任务时可在原请求中添加 `options` 对象。单步计划可以设置一个前置条件，可同时配置定时器。

|用途|options 示例|行为|
|---|---|---|
|定时| `{"cron":"0 0 9 * * MON-FRI","timezone":"Asia/Shanghai","misfire":"ONCE"}` |Spring 六字段 Cron，定时输入使用 objective。超过 5 秒视为漏触发，默认 SKIP，ONCE 只补一次。reentry 默认 SKIP，ALLOW 允许重叠排队，执行仍受任务并发限制。|
|等待用户| `{"waitType":"USER_INPUT","correlation":"request-1"}` |POST `/signals`，正文 `{"correlation":"request-1"}`。每条信号只消费一次，允许提前提交。|
|等待成功| `{"waitType":"TASK_COMPLETED","correlation":"301"}` |同账户运行 301 成功后恢复。|

1. GET `/tasks?state=ACTIVE&limit=20` 或 `/approvals?status=PENDING&limit=20`，使用响应头 X-Next-Cursor 翻页。GET `/tasks/{id}` 读取 ETag，作为 If-Match 传给 POST `/tasks/{id}/pause` 或 `/tasks/{id}/activate`。恢复时跳过暂停期间的周期。
2. 运行进入 WAITING_USER 后，GET `/runs/{id}/audit` 核对原文、目标和摘要。POST `/approvals/{id}/decision`，If-Match 传审批 version，正文为 `{"approved":true,"payloadHash":"原摘要"}`。过期、重放、摘要或版本冲突返回 409。批准后后台复核目标、正文摘要和有效期。TIMEOUT 先进入 WAITING_EVENT，再按调用号查询本地回执。审计中的 calls 记录实际模拟调用次数。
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

204 表示请求已处理，不能据此推断外部操作已撤回。初始化基线创建任务、执行记录、框架检查点和预算表。运行 `mvn -pl application -am verify`，集成测试会使用临时 PostgreSQL 验证空库、重复初始化、并发触发、跨实例重放、快照保护与账户隔离。

## 设备与 Agent 工具

设备配对后通过 WebSocket 上报能力。平台为当前用户的内置 Agent 装配已启用且在线的设备连接器提供的普通工具。业务步骤由 Agent 按用户指令组织。详见[设备协议和能力](docs/device/README.md)。

从源码运行桌面客户端需要 Go 1.22.2 以上。Linux 使用 Secret Service 保存配对凭据。客户端无需安装 Node.js 或 Playwright 即可连接平台，即使没有可用工具也能上线。

```bash
cd clients/desktop-worker
go run . -server http://127.0.0.1:8080
```

如需浏览器工具，请安装 Node 24 和工作台依赖，在 `web-studio` 目录运行 `pnpm exec playwright install chromium`。Linux 上调用浏览器工具需要 systemd-logind 和已解锁的活动会话。

在「设备连接器」可以编辑网站列表，留空允许全部网站。启动时指定 `-site` 进入强安全模式，例如 `-site 're:https://(www|top)[.]baidu[.]com'`。此时平台只能查看。详见[网站规则与同步](docs/device/README.md#网站规则与同步)。

在设备连接器生成配对码，在终端依次输入设备名、配对码和 YES。回到工作台核对能力并启用设备连接器。浏览器就绪后可用导航、无障碍树、按钮点击和文本输入。运行 `BABATA_BROWSER_TEST=1 go test ./...` 可在本地测试页验证连续操作。手机端见 [Android 语音输入](clients/android-worker/README.md)。

## 模型和工具 API

[模型连接器](docs/Degsion.md#24-连接器)目前支持 OpenAI 兼容协议。模型实例和修订分别存储在 `model_connector` 和 `model_connector_revision`，发布 Agent 时绑定具体修订。

以下接口均以 `/api/v1` 开头，使用当前账户的 Bearer 访问令牌。首次启动由 Liquibase 在空库中建表。实体主键由 Yitter 生成，数据库使用 BIGINT，接口用十进制字符串传递 ID，以免浏览器丢失精度。调试和会话的 runId 保留 UUID，持久任务的 runId 使用十进制字符串。

1. 配置后端主密钥。API Key 使用 AES-256-GCM 加密入库，绑定账户和服务地址。响应只返回 `apiKeyConfigured` 标志。
2. `POST /connectors/models` 提交 `{"implementation":"openai-compatible","name":"assistant","baseUrl":"https://api.openai.com/v1","apiKey":"<API Key>","modelKey":"模型名称","timeoutSeconds":30}`。可选参数包括 temperature、maxTokens 和 enabled。默认允许 OpenAI 和 DeepSeek，可用 BABATA_MODEL_BASE_URLS 配置完整地址白名单。仅回环地址允许 HTTP。
3. `GET /connectors/models` 分页列出实例。`PUT /connectors/models/{id}` 提交完整配置，地址不变时可留空 apiKey。每次保存产生新 revisionId。Agent 发布时固定修订，修改模型或密钥后需重新发布，旧版本仍使用原密钥。停用实例可阻止所有版本发起新调用。
4. `POST /connectors/models/{id}/test` 会向已配置模型发送一次简短提示，可能产生费用。成功返回 `{"ok":true}`，失败返回统一的 502 错误，不回传模型内容或上游错误。
5. `GET /capabilities` 返回内置工具。内置 Agent 的新旧版本都自动获得两个工具，模型需支持工具调用。历史版本里的模拟天气引用在读取时忽略。
6. 使用上一步返回的工具 ID 调用 `POST /capabilities/{id}/invoke`，携带请求头 `Idempotency-Key: tool-001`。请求仍需登录。输入输出按账户保存，同键同参数重放已存结果，换参数返回 409。并发首次查询可能访问上游多次，只保存首个提交的结果。查询最新信息需换新键。

|工具|模型函数名|请求示例|行为|
|---|---|---|---|
|当前时间 `current.time@1`|`current_time`|`{"timezone":"Asia/Shanghai"}`|返回带时区偏移的日期时间、星期、时区及毫秒时间戳。传 `{}` 使用服务器时区。|
|网络搜索 `web.search@1`|`web_search`|`{"query":"上海博物馆 官网","limit":5}`|返回标题、来源链接和摘要，默认 5 条，可设 1 到 10 条。关键词最多 256 个字符。|

网络搜索使用必应公开搜索页面，无需密钥。服务器须可通过 HTTPS 访问 www.bing.com 和区域站点 cn.bing.com。仅向搜索服务发送关键词，不抓取结果链接。不要在查询中包含凭据或私人数据。搜索结果属于外部不可信内容。网络异常、验证页或页面结构变化可能导致接口返回 502。

## Agent 草稿、发布和调试

以下请求使用同一账户，路径以 `/api/v1` 开头。需要先创建模型连接器。capabilityRefs 可省略，历史配置不会限制工具可用范围。

| 操作 | 请求 | 请求体或条件 |
|---|---|---|
| 创建 | POST /agents | `{"name":"查询助手","kind":"CHAT_CLIENT","description":"时间与搜索演示"}` |
| 列表与详情 | GET /agents、GET /agents/{id} | 列表支持 page 和 size，详情返回当前修订号 version、currentVersionId、hasDraft |
| 保存草稿 | PUT /agents/{id}/draft | `{"modelConnectorId":"102","instructions":"使用工具查询时间和公开资料，搜索时附上来源","capabilityRefs":[]}` |
| 查看草稿 | GET /agents/{id}/draft | 草稿不存在时返回 404 |
| 发布 | POST /agents/{id}/publish | 无请求体。返回不可变版本，清除已发布草稿 |
| 查看版本 | GET /agents/{id}/versions、GET /agents/{id}/versions/{versionId} | 列表按发布序号倒序，支持 page 和 size |
| 切换版本 | POST /agents/{id}/versions/{versionId}/activate | 无请求体。保留未发布草稿 |
| 调试 | POST /agents/{id}/test-runs | `{"text":"请搜索上海博物馆官网"}`。可另传 versionId 指定历史版本 |

保存、发布和切换需提交最近一次写操作或详情返回的 ETag，例如 `If-Match: "0"`。修订号随每次写操作递增，与发布序号 versionNo 分开。发生 409 后重新获取详情，核对修改再提交。首次发布后可从历史版本的 configuration 复制出新草稿。

调试接口同步调用已配置模型，可能产生费用，可调用本人在线设备的能力。不会建立持久会话。测试套件使用本地模拟模型，执行 `mvn -pl application -am -Dtest=SecurityIntegrationTest#agentPublishingIsAtomicImmutableAndOwnerScoped -Dsurefire.failIfNoSpecifiedTests=false test` 可独立验证发布和调试流程。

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
| POST /api/v1/conversations | 请求体 `{"agentConnectorId":"401","title":"时间查询"}`。title 可选 |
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

## 按目标自动编排

向 Babata 描述目标和输入。单个能力或已有流程足够时，助手可直接引用目录版本。需要组合时，助手生成固定图，或者在需要中间证据时提出动态计划。生成计划当前使用即时触发，确认后才在同一事务内发布和启动。定时与事件能力的范围见[持续任务](#b2-对话创建持续任务)。

### 参数与授权

- 通过 `GET /api/v1/capabilities/search` 读取完整引用、Schema 和权限。除默认工具外，先发布需要的能力并配置调用额度。图的发布不代替能力发布。
- 固定图的 `CALL` 节点使用目录引用。每个输入字段可填 JSON 常量、`${input.start}`、`${steps.a.output}` 或 `${steps.a.output.next}`，直接传值，保留类型。引用必须占整个字段。图入口使用实际参数复核，前驱值在投递前复核。资产字段按媒体类型、件数和单件大小校验。
- 声明式画布使用 `schemaVersion: 2`，顶层含 `entry` 与 `policy`。节点 `id`、`type` 放在节点顶层，`ref` 与 `input` 放在 `data`。边使用 `sourceNodeID` 和 `targetNodeID`。自由布局读取 `document`，固定布局读取 `execution`。声明式节点复用持久图执行器。原生插件文档保留独立的运行审批。
- 查看 `GET /api/v1/runs/{runId}/steps`。图内非只读操作以 `APPROVE_调用编号` 标出。用该编号读取 `GET /api/v1/capabilities/calls/{id}`，核对引用、输入和摘要后向对应的 `/decision` 提交 `approved` 和原始 `digest`。重复确认只返回原回执。异步调用释放租约，按原键查账。
- 操作以同次运行、版本引用和规范化实参识别。修订不重置预算。未知结果、授权变化或预算耗尽时暂停，查看步骤原因并人工核账，必要时取消该轮。只有明确的 `USER_INPUT` 订阅可通过信号确认。不要用新键重发结果未知的操作。

FlowGram 原生画布的保存、审批和持久运行见[后端接入说明](docs/flowgram.md)。

### 文件队列扩展的隔离测试

在 Linux 安装 Python 3.11、带 libx264 的 FFmpeg 和 ffprobe。为后端和 Worker 准备同一私有目录，目录须持久化，禁止通过 Web 静态资源直接暴露。在仓库根目录执行以下命令。

```bash
export BABATA_CREATIVE_CONTRACTS="$PWD/clients/creative/contracts.json"
export BABATA_CREATIVE_DIRECTORY="$HOME/.local/share/babata/creative"
install -d -m 700 "$BABATA_CREATIVE_DIRECTORY"
python3.11 -m venv /tmp/babata-creative
export P5_PYTHON=/tmp/babata-creative/bin/python
"$P5_PYTHON" -m pip install -r clients/creative/requirements.txt
"$P5_PYTHON" -B clients/creative/worker.py "$BABATA_CREATIVE_DIRECTORY" --demo
```

在后端启动环境中设置相同的目录与清单。清单属于可选扩展，未配置时平台不注册这些模板。旧文件队列的下载也需要保留对应注册表和私有目录。演示模式用提示词生成测试色卡，视频和模型均由本地工具实际制作。

1. 打开“工作流工作室”，输入新名称。默认图将 `concept` 的图片资产传入 `clip`。点击“校验并发布”，输入一段文字后点击“运行已发布版本”。
2. 在任务中心检查等待和完成状态，分别下载 PNG、3 秒 MP4 和质检报告。API 使用 `GET /api/v1/creative/{stepId}/asset` 和 `/qa`，仅已完成步骤的所属账户可下载。
3. 重开草稿，选中 clip，将能力切换到“浮雕 · Blender”。在高级 JSON 中可给该节点增加 `"targetHeightMm":160`，范围 1–500。应用并发布新版本。下载 GLB 和报告，检查实际高度、体积、法线、连通组件、非流形边、UV 和纹理。此模板制作带纹理的图片浮雕，未做打印认证。
4. 如需单独重做视频，创建单节点工作流，使用 `video.compose@1` 并将 `artifactId` 映射到 `${input.text}`。运行时传入已成功图片步骤的十进制 ID，即可复用原图。

真实 ComfyUI 使用同机 `127.0.0.1:8188`。将审核过的 API 格式工作流对象放在模板 JSON 的 `prompt` 字段，`positive` 和 `output` 分别填写正向文本节点和 SaveImage 节点的字符串 ID。用 `--template /绝对路径/模板.json` 替换 `--demo`。Worker 只替换正向节点的 `inputs.text`。首次投递保存 prompt ID，重启继续查 history。提交超时且未拿到 ID 时先在 ComfyUI 核对，避免重复提交。当前版本一个目录仅运行一个 Worker。

### 动态计划和团队

下面的请求路径相对 `/api/v1`。把 Agent 引用换成本账户已发布的定义和版本 ID。向 `POST /workflows` 提交以下草稿，使用创建响应中的 version 作为 If-Match 调用 `POST /workflows/{id}/publish`，再携带 Idempotency-Key 向 `POST /workflows/{id}/runs` 发送 `{"text":"根据给定材料整理结论并复核"}`。

```json
{
  "name": "证据复核",
  "schemaVersion": 1,
  "planner": "agent:101@202",
  "evaluator": "agent:102@203",
  "candidates": ["agent:103@204"],
  "policy": {"tokenBudget": 32000, "timeoutSeconds": 900, "maxSteps": 20, "maxParallel": 2}
}
```

Planner 仅能引用候选池中的版本。助手输入为文本，网关能力输入为字段映射。同轮依赖使用本轮的 stepId，可乱序声明。历史成功输出以完整步骤编号引用，例如 `${steps.v1_work_collect.output.items}`。以下是使用单个文本助手的示例。

```json
{"steps":[
  {"stepId":"check","ref":"agent:103@204","input":"复核依据","dependsOn":["collect"],"deliverable":"复核结果"},
  {"stepId":"collect","ref":"agent:103@204","input":"整理材料","dependsOn":[],"deliverable":"结论和依据"}
]}
```

Evaluator 输出如 `{"decision":"PASS","reason":"已交付"}`。REPLAN 最多三次，每次递增运行计划版本并保留之前的步骤。USER_INPUT 等待用户在任务中心确认本轮结果，也可将运行树中的 confirmation 作为 correlation 提交给 `POST /signals`。FAIL 终止运行。总步骤限制包含规划、评估、等待和最终汇总。动态计划必须配置共享 Token 预算和总时限。

嵌套团队沿用 `/teams` 的草稿和发布接口。将成员 ref 设为 `team:子团队定义ID@子团队发布版本ID`，取自发布响应的 definitionId 和 id。父团队示例策略为 `{"maxDepth":2,"maxCalls":2,"maxParallel":1}`。示例允许一次子团队委派和一次叶子 Agent 调用。各层关键词都须命中，最多四层，父层深度须大于子层，父层的并发、预算和时限不能超过子层上限。每层使用各自的版本授权。

### 回归与回退

执行 `mvn clean verify` 后运行 `python3 scripts/check-core-package.py`。本次无数据库迁移。回退前停止创建新图，等待或取消活动运行并核对未决回执。旧服务不能消费新的 CALL 步骤，应保留对应版本的执行器直至运行结束。保留历史版本、账户授权记录和目录资产，再切换应用版本。

```bash
(cd clients/creative && "$P5_PYTHON" -B -m unittest)
(cd web-studio && npm test && npm run build)
mvn -pl application -am test '-Dtest=DynamicPlanTest,SecurityIntegrationTest#dynamicReplan+plannerConfirmation+nestedTeam+creativeWorkflow' -Dsurefire.failIfNoSpecifiedTests=false
```

设置 P5_PYTHON 时，创作集成测试会启动独立进程生成图片和视频。省略时使用测试清单。浏览器回归沿用 StudioE2eIT。创作与模拟转写使用不同版本授权，暂不支持放入同一张图。

## B4 从对话运行已发布的工作流

先在账户中发布工作流，在对话中说明目标和输入。Babata 可从目录选择适用版本，无需固定命令或工作流编号。核对提案中的版本与输入后确认。若定义重新发布，旧提案不可执行。重复确认已提交的卡片只返回原回执。

动态计划的 `policy.allow` 需留空。模型只使用本次冻结的助手和已授权能力。同一能力可用于多个不同的获准操作。三次重规划之后仍需修订或下一轮放不下时，前往任务中心查看各轮成果，选择确认或取消。

以下为可选文件队列清单中的旧版固定图模板，输入资产须来自当前账户。

- `blender.hull@1` 接收横排等宽的正、侧、俯三张方形轮廓图，白色为实体，三图须等比例对齐。按 32³ 体素求交、焊接、校正法线、三角化、导出并回读 GLB。适合轮廓近似，无法还原轮廓不可见的凹面。
- `video.montage@1` 将偶数宽图片的左右两幅各显示两秒。管理员在当前私有作业目录放入已获授权的 `0.wav`、`1.wav` 和对应的单行 UTF-8 字幕 `0.txt`、`1.txt`。素材齐备后启动，每段音频裁剪或补静音至两秒。交付 H.264、AAC、mov_text 三轨 MP4。未开放聊天指定文件路径或远程下载。

按 [B4 验收记录](docs/b4-acceptance.md) 复验。真实规划单独执行 `python3 scripts/verify-b1-live.py --b4`，使用 B1 相同的三个模型变量，可能计费。设备和外部服务的未验收项见记录。
