# Babata

个人智能助手平台。见 [设计](docs/Degsion.md)、[任务进度](tasks.md) 和 [版本矩阵](docs/version-matrix.md)。

## 构建

使用 JDK 21、Maven 和可访问的 Docker daemon。在根目录执行 `mvn verify`。迁移测试会创建并关闭独立的 PostgreSQL 17 容器，无需先启动 Compose。

默认使用脚本模型。需要真实调用时，在本地安全设置 BABATA_MODEL_URL、BABATA_MODEL_KEY、BABATA_MODEL_NAME，再执行 `BABATA_LIVE_TEST=true mvn -pl agent -am test`。此操作会向配置的服务发送一条测试提示词，可能产生费用。

## 本地基础设施

从项目根目录执行以下命令。首次运行生成本地密码，重复启动保留原文件。

```bash
cd deploy/compose
umask 077
grep -qs '^MINIO_ROOT_PASSWORD=' .env || printf 'MINIO_ROOT_PASSWORD=%s\n' "$(openssl rand -hex 24)" >> .env
docker compose up -d --wait
./check.sh
```

检查脚本需要 Bash、curl（支持 AWS SigV4）、OpenSSL 和 Python 3。当前 Compose 发布 PostgreSQL 5432、MinIO 9000、Keycloak 18080 到所有网卡，开发配置仅适合受信任的本机环境。首次启动导入 babata 认证域。使用 `docker compose down` 停止服务并保留数据。

IDEA 运行 Application 时使用 JDK 21、application 模块，按需在 Environment variables 选择 deploy/compose/.env。默认使用 application.yml 中的本地数据库配置。cli profile 单独使用 BABATA_MODEL_URL、BABATA_MODEL_NAME 和 BABATA_MODEL_KEY，仍需 test Agent 记录。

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
- 在「模型管理」添加提供商，复制页面生成的变量名，在后端 IDEA 运行配置或后端加载的 .env 中为它设置 API Key，重启后端。前端只填写别名，切勿把密钥放入 VITE_ 变量。在模型配置中填写模型 ID 后测试连接，调用真实模型可能计费。
- 可在「工具与授权」开启模拟天气并试运行。进入「Agent 工作室」创建助手，选择模型、填写系统指令、按需勾选工具并发布。在「调试」中测试版本，或开始对话。会话顶部的 Token 按钮展示输入、输出和完成轮次，切换版本只影响新会话。

在 `web-studio` 下执行 `pnpm test` 运行事件流测试，`pnpm build` 执行类型检查并构建到 `dist/`。

### 浏览器冒烟测试

`pnpm exec playwright install chromium` 安装浏览器。`pnpm e2e` 会单独构建到 `dist-e2e/`，启动 15173 预览和 18999 模拟模型，并写入测试账户数据。运行前需准备独立的测试环境。

1. 在 18180 的测试 Keycloak 导入开发 realm，将回调和 Web Origin 端口改为 15173，创建 `studio` 用户，将其密码通过环境变量 `STUDIO_TEST_PASSWORD` 提供给 Playwright。
2. 在 18089 启动使用测试数据库的后端，设置 `BABATA_OIDC_ISSUER=http://127.0.0.1:18180/realms/babata` 和 `BABATA_MODEL_BASE_URLS=http://127.0.0.1:18999/v1`。按测试账户的 ownerId 设置别名 CHAT 对应的后端密钥变量，模拟服务仅接受固定测试值 `test-only`。
3. 执行 `pnpm e2e`，可在 `test-results/` 查看登录、工作台、会话及手机布局截图。

## 认证和授权

开发环境使用 http://127.0.0.1:18080 的 Keycloak，管理员为 admin，首次启动密码由 Compose 的 KC_BOOTSTRAP_ADMIN_PASSWORD 设置。已有数据库不会重新导入同名 realm。该配置仅适用于本机，正式部署需使用 HTTPS。未预置业务用户，可在 babata 域中创建。

- 前端客户端 babata-web 使用授权码与 PKCE S256，开发回调位于 http://127.0.0.1:5173/。API 只接受 Bearer 访问令牌，默认 audience 为 babata-api。
- 可通过 BABATA_OIDC_ISSUER、BABATA_OIDC_JWKS、BABATA_OIDC_AUDIENCE 修改配置。默认 issuer 为 http://127.0.0.1:18080/realms/babata。改变端口时需要同步调整 issuer。
- GET /api/v1/me 返回当前账户的 ownerId。未登录返回 401。服务端按 issuer 与 sub 绑定 UUID，不接受请求指定账户。
- 环境密钥名称由 BABATA_SECRET_、去掉连字符的大写账户 UUID、下划线和大写别名拼成。解析器仅查当前账户的命名空间。
- 只读授权按账户、作用域、资源、来源和数据范围精确匹配。默认需要审批，当前只允许显式 READ_ONLY 且未过期、未撤销、有余额的授权。工具实际接入见 CAP-01。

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
- 请求 SSE 时先检查 HTTP 状态及 Content-Type。流开启后只通过事件通知终态，客户端以 runId 和 sequence 区分运行与事件顺序。取消成功返回 204，无响应正文，原事件流收到 run.cancelled。

## 模型和工具 API

以下接口均以 `/api/v1` 开头，使用当前账户的 Bearer 访问令牌。首次启动按空项目建表，不导入旧模型或明文凭据。005 变更若发现非空旧表会停止，避免误删。

1. 使用 `GET /me` 查看 ownerId。按上述规则设置 CHAT 别名对应的环境变量，重启应用让新变量生效。
2. `POST /model-providers` 提交 `{"name":"openai","baseUrl":"https://api.openai.com/v1","secretRef":"CHAT"}`。默认允许 OpenAI 和 DeepSeek，BABATA_MODEL_BASE_URLS 可覆盖为逗号分隔的完整地址。只允许 HTTPS，回环地址可用 HTTP。
3. `POST /model-profiles` 提交 `{"providerId":"提供商UUID","name":"assistant","modelName":"模型名称","timeoutSeconds":30}`。temperature 和 maxTokens 可省略。两个资源均可用 GET 列表查询，page 从 1 开始，size 默认 20，最大 100。
4. `POST /model-profiles/{id}/test` 会向已配置模型发送一次简短提示，可能产生费用。成功返回 `{"ok":true}`，失败返回统一的 502 错误，不回传模型内容或上游错误。
5. `POST /capabilities/mock-weather/enable` 仅启用本人的模拟天气，授权一小时内最多 20 次。用 `GET /capabilities` 查询可用授权。
6. `POST /capabilities/{id}/invoke?grantId={grantId}` 携带请求头 `Idempotency-Key: weather-001` 和 JSON `{"city":"上海"}`。同一账户重复相同请求会返回原结果，换参数复用键返回 409。只读模拟工具在数据库事务中执行，输入输出会保存在调用记录中，请勿提交敏感数据。

## Agent 草稿、发布和调试

以下请求使用同一账户，路径以 `/api/v1` 开头。需要先创建模型配置。如需模拟天气，请先启用 `mock.weather@1`，否则将 capabilityRefs 设为空数组。

| 操作 | 请求 | 请求体或条件 |
|---|---|---|
| 创建 | POST /agents | `{"name":"天气助手","kind":"CHAT_CLIENT","description":"模拟天气演示"}` |
| 列表与详情 | GET /agents、GET /agents/{id} | 列表支持 page 和 size，详情返回当前修订号 version、currentVersionId、hasDraft |
| 保存草稿 | PUT /agents/{id}/draft | `{"modelProfileId":"模型配置UUID","instructions":"使用工具查询模拟天气","capabilityRefs":["mock.weather@1"]}` |
| 查看草稿 | GET /agents/{id}/draft | 草稿不存在时返回 404 |
| 发布 | POST /agents/{id}/publish | 无请求体。返回不可变版本，清除已发布草稿 |
| 查看版本 | GET /agents/{id}/versions、GET /agents/{id}/versions/{versionId} | 列表按发布序号倒序，支持 page 和 size |
| 切换版本 | POST /agents/{id}/versions/{versionId}/activate | 无请求体。保留未发布草稿 |
| 调试 | POST /agents/{id}/test-runs | `{"text":"上海的天气如何？"}`。可另传 versionId 指定历史版本 |

保存、发布和切换需提交最近一次写操作或详情返回的 ETag，例如 `If-Match: "0"`。修订号随每次写操作递增，与发布序号 versionNo 分开。发生 409 后重新获取详情，核对修改再提交。首次发布后可从历史版本的 configuration 复制出新草稿。

调试接口同步调用已配置模型，可能产生费用，使用当前仍有效的工具授权。不会建立持久会话。测试套件使用本地模拟模型，执行 `mvn -pl application -am -Dtest=SecurityIntegrationTest#agentPublishingIsAtomicImmutableAndOwnerScoped -Dsurefire.failIfNoSpecifiedTests=false test` 可独立验证发布和调试流程。

## AgentRuntime 与流式调试

同步 `POST /api/v1/agents/{id}/test-runs` 返回 versionId、output、runId 和 usage。使用同一请求体调用流式接口，需提供已登录账户的访问令牌。两种模式都调用已配置模型，可能产生费用。

```bash
curl -N -X POST "http://127.0.0.1:8080/api/v1/agents/$AGENT_ID/test-runs/stream" \
  -H "Authorization: Bearer $ACCESS_TOKEN" \
  -H 'Content-Type: application/json' -H 'Accept: text/event-stream' \
  -d '{"text":"上海的模拟天气如何？"}'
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
| POST /api/v1/conversations | 请求体 `{"agentId":"UUID","title":"天气咨询"}`。title 可选，也可传 agentVersionId 指定历史版本 |
| GET /api/v1/conversations | 按最近发送时间倒序列出自己的会话 |
| GET /api/v1/conversations/{id} | 读取标题、Agent 和绑定的版本 |
| POST /api/v1/conversations/{id}/messages | 发送 `{"text":"上海天气如何？"}`，返回本轮终态事件 |
| POST /api/v1/conversations/{id}/messages/stream | 同样的消息请求体，通过 SSE 返回增量和终态 |
| GET /api/v1/conversations/{id}/messages | 按 sequence 正序读取消息、运行状态和助手回复的用量 |
| GET /api/v1/conversations/{id}/usage | 汇总成功轮数和模型报告的输入、输出、总 Token 数 |

列表接口使用 page 和 size，默认第 1 页、每页 20 条，最多 100 条。每条新用户消息必须提供独立的 Idempotency-Key，长度不超过 128。网络重试沿用原键及内容，已结束的请求返回同一个终态，不重复调用模型。同一会话并发发送或复用键更改内容返回 409。重试已失败的推理需使用新键。

```bash
curl -N "http://127.0.0.1:8080/api/v1/conversations/$CONVERSATION_ID/messages/stream" \
  -H "Authorization: Bearer $ACCESS_TOKEN" \
  -H "Idempotency-Key: $MESSAGE_KEY" \
  -H 'Content-Type: application/json' \
  -d '{"text":"上海天气如何？"}'
```

会话发送会调用所选模型，可能产生费用。用量为成功轮次的模型报告值，不代表实际账单。失败、取消时保留用户消息及状态，不把增量文本当作助手回复。服务重启后仍能查询和使用已完成历史。异常退出留下的运行中记录，在创建时间满 150 秒后的下次发送时标记为中断。
