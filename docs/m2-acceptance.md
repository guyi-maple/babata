# M2 同网直连与探测验收

对应 [设计方案第 5 节](design.md#5-m2-同网执行)。M2 在[资源管理](m1-acceptance.md)基础上增加 HTTP JSON 和 MCP 驱动、服务端 DIRECT 解析与健康记录。当前只向登录用户开放本账户的管理探测。一次成功探测不发布能力，也不授予任务调用权。

## 部署配置

在实际运行资源服务的进程中配置 Spring 属性。默认执行位置为 Server，默认允许目标为空。示例地址仅供说明，替换为已核准的服务和数字 IP。

```properties
babata.resources.executor-id=office-server
babata.resources.allowed-targets=http|http://192.0.2.10:8080/state|192.0.2.10|,mcp|https://orders.example.org/mcp|192.0.2.11|ORDERS_V1
```

- 每项依次填写驱动键、完整 URL、固定 IP 和凭据版本别名，以竖线分隔。无认证时保留末尾竖线。多项用逗号分隔，主机、端口、路径和别名必须匹配。URL 不含认证信息、查询参数和片段。部署范围内只登记所有相关账户可探测的服务，无认证入口尤其需要注意。
- 执行端将域名绑定到指定 IP，保留 TLS 主机名校验和系统信任链，不跟随重定向，不自动重试。只对 HTTPS 目标附加 Bearer 凭据，沿用账户隔离的 `BABATA_SECRET_<账户ID>_ORDERS_V1`。轮换时使用新别名并显式修改入口。凭据不能写入资源配置。
- 同一进程使用一个执行位置标识。不同网络位置使用不同标识和允许列表。每次探测或调用使用独占连接池，MCP 同一会话内复用，结束后关闭。每个响应最多 1 MiB。总时限从资源 config.timeoutMs 读取，默认 5000 毫秒，限制在 100–60000 毫秒。
- MCP 使用 Java SDK 2.0.0 的消息、类型和序列化，HTTP 传输使用 Apache HttpClient 5 统一落实地址与连接限制。支持 2025-03-26、2025-06-18、2025-11-25 三个协议版本的同步请求，响应为 JSON 或有限 SSE。工具发现最多 256 个名称、16 个后续游标。仅返回候选名，不自动绑定。未支持长连接订阅、stdio 或异步任务。

## 配置和探测

沿用 [M1 管理调用示例](m1-acceptance.md#管理调用示例) 的资源定义、能力定义、草稿、绑定和启用流程。替换示例中的 fixture 驱动，使用以下两组配置之一。内部调用仅允许 READ 且风险为 LOW 或 MEDIUM 的已启用操作，风险缺省为 HIGH。工具结果必须符合定义的输出 Schema。

| 项目 | HTTP | MCP |
|---|---|---|
| allowedDrivers | `["http"]` | `["mcp"]` |
| 入口 PUT 请求体 | `{"mode":"DIRECT","driverKey":"http","endpoint":{"url":"http://192.0.2.10:8080/state"}}` | `{"mode":"DIRECT","driverKey":"mcp","endpoint":{"transport":"streamable-http","url":"https://orders.example.org/mcp"},"credentialRef":"ORDERS_V1"}` |
| 操作 PUT 请求体 | `{"operation":"GET","mapping":{}}` | `{"operation":"list_orders","mapping":{"rename":{"status":"state"},"constants":{"limit":5}}}` |
| 输入 | 空对象，不能覆盖请求参数 | 在 inputSchema.properties 声明 status |
| 探测 | 仅发送 HEAD，服务须支持该方法 | initialize、initialized、tools/list，有会话标识时尝试 DELETE |
| 测试中的业务输出 | `{"celsius":26}` | `{"ids":["O-1"]}`，文本不自动解析为结构化结果 |

设置 `BASE` 为含 /api/v1 的根路径，`TOKEN` 为登录令牌，`ID` 为已启用资源编号。管理探测无需传入地址、操作名或凭据。

```sh
curl -fsS -X POST -H "Authorization: Bearer $TOKEN" "$BASE/resources/$ID/probe"
curl -fsS -H "Authorization: Bearer $TOKEN" "$BASE/resources/$ID" | jq .health
```

探测接口返回 executor、revision、accessRevision、checkedAt、status、candidates 和可选 errorCode。候选只在本次响应出现。网络失败也可返回 HTTP 200，需检查状态。READY 表示协议探测成功，AUTH_FAILED 表示认证失败，UNREACHABLE 表示网络或协议错误，UNKNOWN 表示尚未探测、配置已变更或策略未允许等。禁用和过期回写返回 409，跨账户访问返回 404。失败探测不修改资源启用状态。

业务执行仅在内部 `ResourceExecution.invoke` 验证。调用方必须提供可信账户、资源 ID、已冻结的资源 revision、能力定义 ID 与输入。每次协议发送前复查该账户下的修订和启用状态。编辑入口后资源 ID 保持不变，旧引用不能继续投递。M3 才接入任务网关、发布授权、审批和对外调用 API。

## 离线回归

使用 JDK 21、Maven、Docker 兼容服务和已缓存的 PostgreSQL 17 镜像及依赖。测试自行启动随机端口的两个环回服务和临时数据库，不需要实际设备、MCP 服务、VPN 或外部模型。

```sh
mvn -o -pl application -am test \
  '-Dtest=DirectPolicyTest,SecurityIntegrationTest#direct*Resource+resourceRegistryLifecycle,TaskMigrationTest,ArchitectureTest,SourceLayoutTest' \
  -Dsurefire.failIfNoSpecifiedTests=false
mvn -o clean verify
python3 scripts/check-core-package.py
```

- DirectPolicyTest 验证驱动键冲突、两个执行位置的独立策略、凭据版本和明文通道拒绝。
- directHttpResource 验证只探测不读取、不同路径、输入覆盖拒绝、跨账户、地址迁移、过期回写、401、重定向、超时、超限和输出不符。
- directMcpResource 验证初始化、候选、参数映射、SSE、工具缺失、协议错误、纯文本拒绝、会话释放和发现期间禁用。
- TaskMigrationTest 验证 [005-resource-health.sql](../common/src/main/resources/db/changelog/changes/005-resource-health.sql) 的追加迁移、重复初始化及实体映射。

## 回退

升级前备份数据库。需要停止直连时先禁用相关资源，等待在途会话结束，清空部署允许列表并重启执行端。回退至 M1 应用时保留新增表和 Liquibase 记录。M1 可继续管理已有配置，缺少驱动时不能重新启用。

## 本次验证记录

2026-12-24 使用 JDK 21、Podman 兼容套接字和临时 PostgreSQL 17，M2 专项测试及 Maven 离线全量构建通过。Surefire 共 102 项，95 项通过，7 项既有外部环境测试跳过，失败和错误均为 0。打包检查覆盖 13 个模块、Web、通用 Worker 和部署输入。HTTP 与 MCP 使用本地模拟服务验证，未连接真实第三方服务、生产凭据或在用数据库。未实测生产 TLS 证书和跨网环境。
