# Babata 资源接入层设计与编码任务书

版本 1.0 · 2026-12-24 · 适用于 Spring Boot / Spring AI 现有项目

## 1. 给编码 Agent 的执行指令

从 M1 开始。首个独立提交只实现资源定义、能力定义、实例、绑定及其校验和查询。该提交必须可以在没有设备在线、没有 MCP 服务、没有 VPN 的情况下完成验收。随后按 M2、M3 交付同网调用闭环。M4 是后续扩展，M5 最后验证组网。未单独安排后续里程碑时，完成 M1–M3 后交付。

先阅读仓库指令、构建文件、现有用户和项目模型、工具注册、MCP 客户端、设备会话、数据库迁移及测试约定。列出复用项和实际落点，再编码。本文的包名、接口和字段是逻辑契约，按仓库现有技术栈调整。沿用已有 ID、鉴权、错误响应、同步或响应式风格。无需为此迁移框架、引入新数据库或拆分微服务。

**当前部署假设**：单个私有化实例，服务端、所有 Agent、设备及资源在同一可路由网络，执行端能直接访问登记的地址。支持已有公网 API 的直接访问。网络互通不授予资源操作权限。无需公网入口、网络控制面、独立 Go 网关或新客户端。现有工具和会话继续工作。

## 2. 用一个场景检查设计

管理员登记公司 MCP 和家庭自动化 HTTP 服务。两者可以在同一台主机上，端口或路径不同。用户问“查询待处理订单”，Agent 只看到获准的订单查询工具。执行端用自己的 MCP 客户端直接访问已登记服务。管理员随后迁移 MCP 地址，资源 ID、能力名和上层调用参数保持不变。

验收时应能回答三个问题：一个资源能做什么、当前主体可以使用哪些操作、当前执行位置能否完成这些操作。三个答案分别来自能力绑定、授权判断、访问解析。

## 3. 核心模型与边界

| 对象 | 职责 | 示例 |
|---|---|---|
| ResourceDefinition | 定义一类资源的配置契约、支持的驱动与版本 | babata.mcp.server@1 |
| Resource | 有独立 ID、归属和生命周期的实例 | office-orders |
| CapabilityDefinition | 版本化操作语义、输入输出 Schema、风险和副作用 | orders.list@1 |
| CapabilityBinding | 把能力落到该实例的具体操作上 | orders.list → list_orders |
| AccessBinding | 声明该实例如何到达，保存地址和凭据引用 | DIRECT + MCP 地址 |
| ResourceProvider | 可选的发现、探测、同步扩展 | 从 MCP 枚举工具 |
| Driver | 执行协议、参数转换、结果校验 | mcp、http |
| ResourceResolver | 根据执行上下文解析可用访问入口 | DIRECT 解析器 |

一个资源绑定多个能力，同一个能力也可被多个资源实现。访问绑定和能力绑定分别归属资源。首版每个可调用资源只有一个启用的 DIRECT 入口，驱动由该入口指定，必须兼容全部启用能力。草稿可缺少绑定。预留多入口的数据关系即可。

网关是将来负责转发的设备，执行器是运行协议调用的进程。设备可以同时担任二者。M1–M3 无需网关字段，服务端本身就是一个有效执行器。登记设备实体不要求该设备成为流量中转节点。

## 4. M1 · 资源定义与持久化

### 4.1 数据约束

下表用 scope 表示现有项目或工作空间的权限范围。单用户项目复用已有默认归属。所有读写都从认证上下文确定 scope，禁止信任请求体内的 ownerId。

| 逻辑表 | 必备字段 | 约束 |
|---|---|---|
| resource_definition | id, scope, type_key, version, config_schema, allowed_drivers, state | 唯一(scope,type_key,version) |
| capability_definition | id, scope, capability_key, version, description, input_schema, output_schema, effect, state | 唯一(scope,capability_key,version) |
| resource | id, scope, name, definition_id, labels, config, state, revision, created_at, updated_at | 唯一(scope,name)，定义版本固定 |
| access_binding | id, scope, resource_id, mode, driver_key, endpoint, credential_ref, enabled, revision | 同资源最多一个启用入口 |
| capability_binding | id, scope, resource_id, capability_id, operation, mapping, enabled, revision | 唯一(scope,resource_id,capability_id) |
| invocation_record（M3） | id, scope, principal_id, resource_id, capability_id, revision, trace_id, status, duration_ms, error_code | 依调用 ID 去重，沿用现有审计表时补齐字段 |

- 资源类型和能力键使用带命名空间的字符串。禁止为每个新增资源修改核心枚举。版本用正整数，已发布契约不可原地改语义，升级需显式迁移实例。
- Schema 使用项目支持的 JSON Schema 方言，在发布时校验 Schema 本身，禁止自动加载外部引用。配置、输入和输出分别校验，返回字段路径。mapping 首版只允许字段重命名和受控常量，默认同名透传，禁止执行表达式或脚本。
- 内置定义通过幂等迁移或初始化器注册。管理员可新增声明式类型并绑定已安装驱动。未知驱动可保存草稿，禁止启用。新增一个复用 HTTP 驱动的资源类型无需重新编译核心。
- 跨范围引用一律拒绝。删除已引用定义返回冲突。绑定变更和资源 revision 递增使用同一事务，使用乐观锁，避免并发生成两个启用入口。禁用后立即禁止新调用。归档保留审计记录。
- 生命周期使用 DRAFT、ENABLED、DISABLED、ARCHIVED。启用仅校验静态完整性，无需网络。运行健康另存 UNKNOWN、READY、UNREACHABLE、AUTH_FAILED 及探测时间，按执行端区分，禁止一次失败永久禁用资源。

### 4.2 完整的登记示例

下列 YAML 是接口对象的合并展示，供测试夹具使用。首版不要求开发 YAML 导入器。定义引用在写入时解析为同一 scope 下的实际 ID。

```yaml
resourceDefinition:
  typeKey: babata.mcp.server
  version: 1
  allowedDrivers: [mcp]
  configSchema:
    type: object
    properties:
      timeoutMs: {type: integer, minimum: 100, maximum: 60000}
    required: [timeoutMs]
    additionalProperties: false

capabilityDefinition:
  capabilityKey: orders.list
  version: 1
  description: 查询指定状态的订单编号
  effect: READ
  inputSchema:
    type: object
    properties:
      status: {type: string, enum: [pending, completed]}
    required: [status]
    additionalProperties: false
  outputSchema:
    type: object
    required: [ids]
    properties:
      ids: {type: array, items: {type: string}}

resource:
  name: office-orders
  definitionRef: babata.mcp.server@1
  labels: {location: office}
  config: {timeoutMs: 5000}

accessBinding:
  mode: DIRECT
  driverKey: mcp
  endpoint:
    transport: streamable-http
    url: http://192.168.1.100:8080/mcp
  enabled: true

capabilityBinding:
  capabilityRef: orders.list@1
  operation: list_orders
  mapping: {}
  enabled: true
```

示例假定测试 MCP 工具返回结构化对象 {"ids":["O-1"]}。真实服务若仅返回文本，须配置受支持的解析适配或使用文本输出契约，禁止伪造结构化结果。单元和集成测试用本地模拟服务替换示例地址。

### 4.3 管理 API

建议以 /api/v1 为根路径，按项目现有规范调整。管理接口仅向有管理权的主体开放。

| 方法及相对路径 | 行为 |
|---|---|
| POST /resource-definitions、POST /capability-definitions | 创建并校验版本化定义 |
| GET /resource-definitions、GET /capability-definitions | 按键和版本分页查询 |
| POST /resources | 创建草稿，返回 id 和 revision |
| GET /resources、GET /resources/{id} | 按类型、标签、状态、能力筛选，查询实例详情 |
| PATCH /resources/{id} | 更新配置或状态，校验期望 revision |
| PUT /resources/{id}/access-binding | 原子替换首版唯一入口 |
| PUT /resources/{id}/capabilities/{capabilityId} | 新增或更新操作绑定 |
| DELETE /resources/{id}/capabilities/{capabilityId} | 移除绑定，禁止破坏启用约束 |
| DELETE /resources/{id} | 归档并撤销可见性 |
| GET /capabilities?resourceId=... | 只返回当前主体可以调用的能力，隐藏连接配置 |

写操作返回最新 revision，更新时通过 If-Match 或项目等价机制传入。无效配置返回 400，未授权返回 403，跨范围对象按不存在处理，版本冲突或引用冲突返回 409。若移除最后一个能力，要求先禁用资源。

**M1 验收**：完成迁移、领域服务、API、测试夹具与管理调用示例。断网运行测试。用同一驱动新增第二种资源定义，验证无核心代码修改。覆盖非法 Schema、缺字段、重复键、版本锁定、跨范围引用、并发修改、禁用和归档。

## 5. M2 · 同网直连与驱动

在现有模块中提供以下逻辑端口。签名为示意，复用项目实际类型。

```java
interface ResourceResolver {
    ResolvedEndpoint resolve(ExecutionContext ctx, AccessBinding binding);
}
interface ResourceDriver {
    String key();
    void validate(AccessBinding access, CapabilityBinding operation);
    InvocationResult invoke(AuthorizedInvocation call, ResolvedEndpoint endpoint);
}
interface ResourceProvider {
    DiscoveryResult discover(DiscoveryContext ctx);
}
```

1. 启动时按 key 注册驱动，重复 key 明确报错。静态手动登记不依赖 Provider。DIRECT 解析器返回登记的 URI、协议及凭据句柄，凭据由执行端按需获取。
2. 首先复用现有 MCP SDK，实现初始化、工具列表、指定工具调用、协议错误处理和会话释放。工具发现结果仅作为绑定候选，需管理员确认后启用。工具名相同不自动视为语义相同。
3. 再实现受限 HTTP JSON 驱动验证通用性。使用固定 GET 路径 /state，绑定能力 home.temperature.read@1，返回 {"celsius":26}。主机、端口、方法和路径均由管理员确定。禁止模型覆盖目标、认证头或任意重定向。
4. 增加 POST /resources/{id}/probe，仅执行无副作用的探测。连接池按范围、执行端、入口版本及凭据身份隔离。地址或凭据更新后失效旧连接，下一次解析读取新版本。
5. 如已有本地 Agent 执行器，复用其任务通道，按任务下发经授权的最小调用信息，由执行端直连。若仓库尚无本地执行器，先以 Server 执行器完成闭环，用第二个测试执行上下文验证解析隔离，将客户端接入列为 M4。

**M2 验收**：两个本地模拟服务返回预期数据。相同主机的两个端口或路径不会混用。修改入口地址后资源 ID 保持不变。连接超时、认证失败、未知操作、错误输出格式均返回可区分错误。

## 6. M3 · Spring AI 接入和执行安全

调用服务按以下顺序执行。查找可见资源 → 校验用户、任务和具体操作权限 → 校验输入 → 确定执行端与绑定版本 → 解析入口 → 驱动调用 → 校验输出 → 返回结果并审计。执行前重新检查状态和 revision。不得接受模型提供的任意目标地址、驱动名、凭据或用户标识。

```json
{
  "invocationId": "inv-001",
  "resourceId": "res-001",
  "capability": "orders.list@1",
  "input": {"status": "pending"}
}
```

- POST /invocations 与 Spring AI ToolCallback 共用同一调用服务。返回 invocationId、resourceId、status、output、traceId。示例成功输出为 {"ids":["O-1"]}。首版必须指定资源，候选不唯一时提示选择，不自动猜测。
- 为 Spring AI 提供 capability_search 和 capability_invoke 两个基础工具，按会话过滤并限制返回数量。搜索提供描述、资源 ID、能力键和输入契约。禁止向模型暴露内部 endpoint 或凭据。工具返回的数据按外部内容处理。
- 默认只启用已授权的 READ 操作。WRITE 和高风险动作复用已有审批流程，无审批能力时拒绝。调用 ID 重复不得二次执行，同 ID 不同请求返回冲突。超时后对可能有副作用的请求返回结果未知，禁止自动重放。
- 限制超时、并发与响应大小，支持取消和资源释放。大文件复用已有 Artifact 服务，若无此服务，超限返回 RESULT_TOO_LARGE。审计只记录必要元数据，日志不得输出密钥、完整输入或敏感结果。
- 建议错误码包括 RESOURCE_DISABLED、ACCESS_DENIED、INVALID_INPUT、DRIVER_UNAVAILABLE、UNSUPPORTED_ACCESS_MODE、UNREACHABLE、AUTH_FAILED、TIMEOUT、INVALID_OUTPUT。

**M3 验收**：使用模拟模型或直接调用 ToolCallback 验证搜索、调用、禁用后拒绝。两名用户分别测试可见性与调用授权。重复请求只触发一次下游调用。交付可离线执行的集成测试和一份使用真实测试服务的操作说明。

## 7. M4 · 后续扩展

按真实需求增加设备端执行器、stdio MCP、本地硬件插件、异步任务、流式会话和资源租约。蓝牙、串口、桌面等能力采用 DELEGATED，由有权访问本地资源的设备执行。区分执行 Agent 的设备与提供资源的设备。会话固定到原执行端，断线后显式恢复或失败。异步和流式协议不强塞进首版同步接口。

## 8. M5 · 最后验证跨网组网

以下内容不进入 M1–M3 的依赖、启动流程、必填字段或验收条件。

优先支持用户自备 LAN、Tailscale 或其他现有网络。已可达时继续 DIRECT。需要跨站点地址映射时新增 ROUTED 解析器和独立 NetworkProvider，首选验证 EasyTier。网关负责映射，Babata 只维护期望状态。应用层隧道 TUNNELED 留作可选回退。云端主 Agent 默认委托用户网络内的执行器，不把多个租户的私网路由混入共享主机。

### 映射策略

- Resource ID 长期稳定。地址池按用户网络隔离，分配键首选 (networkId, siteId, realIP)。同一站点同一主机的多个资源先共享 VIP，以端口和路径区分。单资源独立 VIP 取决于重复源映射测试。
- 两个站点均有 192.168.1.100:8080 时，分别尝试在两个网关追加以下参数。两条参数分别在不同节点运行，具体版本必须记录。

```sh
# 家庭网关
-n '192.168.1.100/32->10.145.0.1/32'
# 办公网关
-n '192.168.1.100/32->10.145.0.2/32'
```

- 单 IP 代理和等长网段映射有官方文档，以上组合属于待实测假设。不可默认保证同一源 IP 多映射、端口转换、无损热更新或现有会话迁移。
- 按首次引用创建、最后引用删除。迁移要保留 VIP 时使用显式重新绑定操作，检查是否有共享引用。控制端下发带版本的期望路由，网关报告实际状态，失败重试并检查连通性。禁止覆盖用户已有路由。
- 路由不提供端口或业务授权。验证 ACL 匹配转换前还是转换后地址、仅放行指定端口、撤销后既有连接行为、凭据允许的代理范围、TLS 主机名和证书校验。未能隔离时禁用该模式，走受控委托执行。

### PoC 交付

固定 EasyTier 版本，构建两个地址重叠的隔离测试网和第三个调用节点。两个同地址 MCP 分别返回 home 和 office。记录路由表、访问结果、错误及复现步骤。逐项验证 /32 映射、相同源多 VIP、动态增删与重启恢复、端口隔离、网关离线和错误站点防护。无法确认的能力标为未支持，禁止自动回退到有歧义的原始地址。

参考 [EasyTier 子网代理与网段映射](https://easytier.cn/guide/network/point-to-networking.html)。

## 9. 编码交付清单

- 每个里程碑单独提交或提供可独立审查的变更清单。附修改模块、迁移和安全回退步骤，保持原有资源及工具配置兼容。
- 提供从空库到创建定义、登记实例、绑定、启用、发现、调用、禁用的可复现示例。给出仓库实际构建和测试命令、执行结果及未运行项。
- 首版演示环境不安装 EasyTier，不申请网络管理员权限，不新增网络守护进程。已有应用启动和旧工具回归测试通过。
- 区分已完成、模拟通过、真实环境通过和待验证。交付说明明确 M4、M5 的剩余任务。
