# Babata 通用任务平台与资源接入设计

2026-12-24 · 设计提案 · 本轮范围 M1–M3

## 1. 改造结论

**在现有平台上增量改造。** 保留对话、持久任务、能力目录和任务网关，在 `capability` 模块增加资源登记与协议执行能力，由 `task` 将资源操作接入现有发布、预检、审批和回执流程。首版由服务端在可达网络内直连 MCP 或 HTTP 服务。沿用 PostgreSQL、Liquibase 和现有部署方式。

[原平台设计](Degsion.md)继续规定任务、权限、调度和恢复语义。[资源接入设计](Babata-Resource-Design.md)补充资源模型、驱动、测试夹具和网络演进。本文确定两者的衔接方式和仓库改造顺序。下文除现状分析外均为拟实施方案。

| 现状与缺口 | 决策 | 影响 |
|---|---|---|
| 内置工具、独立 Provider、设备已有不同的执行方式。仅靠工具名无法区分两台提供相同操作的服务 | 增加资源实例和操作绑定，目录按实例返回候选 | 已有工具继续使用原引用和授权。新增类型复用已安装驱动时只改账户配置 |
| 原设计要求运行固定目标，新设计要求地址迁移时上层引用稳定 | 分离稳定引用、绑定摘要、发布修订 | 地址改变后可重新发布同一引用，旧审批和旧运行禁止自动跟随 |
| 资源启用、账户发布、网络可达分别回答不同问题 | 独立记录配置状态、调用授权和探测结果 | 断网可登记。探测成功不授予调用权，探测失败也不永久停用 |
| 任务网关已有额度、操作键和回执。新增调用接口若直连驱动会绕开这些约束 | HTTP、模型工具、任务步骤共用网关 | 每个逻辑操作只登记一次，所有入口采用相同的撤权和对账规则 |

## 2. 现有实现与改造位置

| 仓库位置与现状 | 计划改动 |
|---|---|
| `capability` 的 `CapabilityDispatcherImpl.catalog()` 按内置工具补齐目录，`CapabilityEntity` 只有账户、代码和版本等基础信息。现有 `CapabilityBinding` 是候选与摘要工具类 | 保留内置目录和 `capability_invocation`。新增 `cc.guyimaple.project.babata.capability.resource` 子包，操作绑定实体命名为 `ResourceCapabilityBindingEntity`。复用摘要算法，避免类名和表意冲突 |
| `task` 的 `device.service.impl.CapabilitySearchImpl` 已汇总账户候选、计算发布状态 | 从资源查询服务批量取得候选，合入搜索和按引用解析两条路径。增加 `RESOURCE` 种类，沿用 `CapabilityCandidate`、`CapabilityPolicy`，不借用设备 ID |
| `conversation` 的 `BabataPlanner`、`task` 的 `PlanServiceImpl` 和 `CapabilityGatewayImpl` 均有限定调用种类的判断 | 同步扩展提案、计划编译、预检、审批派发和回执处理。统一测试直接调用和持久任务，防止目录可见却无法提交 |
| `CapabilityGatewayImpl` 已通过 `gateway_publication` 和 `gateway_call` 管理发布、确认、额度、投递与查询 | 复用 `preflight`、`prepare`、`decide`、`executeApproved`、`inspect` 的策略和状态推进。增加资源执行分支，沿用 `ProviderReceipt`，不为每个实例注册 Spring Bean |
| `agent` 的 `InteractiveTools` 已携带账户、活动检查和 Spring AI 回调 | 按会话注入搜索、调用回调。由应用装配网关适配器，分离部署经 `task-sdk-starter` 传递受限命令，禁止 agent 依赖 task 实现 |
| `common/src/main/resources/db/changelog` 已有 001–003，`capability/pom.xml` 已引入 Schema 校验器，仓库 POM 未发现显式 MCP 客户端依赖 | 在 master 末尾追加变更集。M2 先核对依赖树和版本管理，再复用或引入兼容的 MCP 客户端。保留现有设备配对、会话、命令与 Worker 协议 |

资源管理 Controller 调用 Service 接口，由实现负责事务、权限、校验和实体转换。持久化遵循仓库 JPA 约定，按账户分页查主实体，再按去重后的键批量加载定义与绑定。跨模块只传契约对象。资源模块不访问任务表，网关不读取资源仓库。

## 3. 目标执行路径

```mermaid
flowchart TD
    Admin[用户或获授权的 Babata] --> Registry[定义、实例与绑定]
    Registry --> Catalog[账户能力目录]
    Catalog --> Planner[对话提案与计划预检]
    Planner --> Task[任务修订、触发器、运行快照]
    Task --> Gateway[任务网关]
    API[调用 API 与 Spring AI 回调] --> Gateway
    Gateway --> Guard[发布、授权、审批、幂等与额度]
    Guard --> Existing[既有工具、Provider、设备]
    Guard --> Resolve[复核资源版本并解析 DIRECT 入口]
    Resolve --> Driver[MCP 或 HTTP 驱动]
    Existing --> Receipt[网关回执与交付证据]
    Driver --> Receipt
    Receipt --> Task
```

普通问答和即时只读查询无需创建长期任务。委派请求经澄清、发现、编排、预检和确认后，原子提交任务修订、触发器、回执和待发事件。预检失败不创建活动触发器。任务仍支持立即、手动、定时和事件触发，关闭对话后由服务端调度，跨会话可查证、暂停、修订和结束。

任务修订保存明确选中的资源引用和授权边界。每次触发核对修订并冻结执行绑定。步骤重试、租约接管和局部重规划保留已完成成果、原操作键和预算消耗。任务等待审批或对账时释放线程。改派资源需重新预检并取得相应授权，长期变更另建任务修订。

## 4. M1 资源登记与版本一致性

### 4.1 数据模型

首版以认证上下文 `OwnerContext.currentId()` 对应的账户作为 scope。后台从已验证的任务身份恢复账户。请求中的 ownerId、角色和授权状态均不能作为依据。持久 ID 沿用 Long，对外按字符串传输。

| 拟新增表 | 核心字段 | 约束 |
|---|---|---|
| resource_definition | owner_id、type_key、version_no、config_schema、allowed_drivers、state | 账户、类型键、正整数版本唯一 |
| capability_definition | owner_id、capability_key、version_no、description、input_schema、output_schema、effect、risk、state | 账户、能力键、正整数版本唯一 |
| resource | owner_id、name、definition_id、labels、config、state、revision | 账户内名称唯一，引用确切定义版本 |
| resource_access_binding | owner_id、resource_id、mode、driver_key、endpoint、credential_ref、enabled、revision | 对启用行建账户与资源的部分唯一索引，首版仅 DIRECT |
| resource_capability_binding | owner_id、resource_id、capability_id、operation、mapping、enabled、revision | 账户、资源、能力定义 ID 唯一，允许多资源实现相同契约 |

各表沿用公共主键与审计字段。引用以账户和目标 ID 组成复合外键，目标表补对应唯一约束。Schema、配置、标签、入口与映射使用 JSONB，凭据只存版本引用。发布时验证 Schema 自身，禁止远程引用。定义发布后语义不可变，升级显式迁移，已引用定义禁止删除。领域样例只进测试夹具。

### 4.2 写入规则

1. 创建 DRAFT，可缺绑定或暂缺驱动。启用前离线校验配置、定义状态、唯一 DIRECT 入口、至少一个启用操作及驱动兼容性。M1 使用静态驱动描述与测试替身，无需连接真实服务。未安装实现不能在生产启用。
2. 映射仅允许同名透传、字段改名和受控常量。拒绝冲突字段、脚本和对目标或认证信息的覆盖。校验错误返回字段路径。
3. 所有更新携带资源的预期 revision。绑定更新、整体约束检查和父资源版本递增同事务完成，竞争失败整体回滚。移除最后一个有效操作或入口前须禁用。DISABLED 可重新校验启用，ARCHIVED 为只读终态，保留历史。
4. 管理查询展示配置完整性和未发布原因。可调用列表只展示当前主体获准的操作。M1 尚未接通网关时仅开放管理查询，不能将启用状态直接当作发布。

### 4.3 引用与迁移示例

稳定引用采用 `resource/{resourceId}/{capabilityKey}@{version}`，键限制为命名空间标识，禁止路径分隔符。绑定摘要覆盖账户、引用、契约与策略、资源 revision、入口与操作绑定版本、驱动、映射、凭据版本和执行端约束。发布记录另有 revision 和额度。运行快照保存三者及可审计的目标版本信息，不保存明文凭据。

例如资源 42 的 `orders.list@1` 由入口 A 迁到 B。管理端以 revision 7 更新地址，提交后版本为 8。引用仍是 `resource/42/orders.list@1`。旧发布摘要失配，立即阻止新派发，失效旧连接。管理员复核并重新发布后，新请求继续使用原资源 ID 和参数。旧计划进入待重新确认状态，已投递到 A 的操作按原回执对账，禁止向 B 补发。首版按整个资源失效，修改标签也会要求重新发布，换取简单、可验证的一致性。

## 5. M2 同网执行

- **解析**。资源服务接收可信执行上下文和冻结引用，复核账户、状态和版本，返回仅执行端可见的入口及凭据句柄。首版执行端为 Server。只连接管理员登记且符合部署访问策略的主机、端口和路径，校验解析地址、TLS 和重定向策略。模型无权改变目标。
- **驱动**。按 key 注册，冲突时启动失败。MCP 首先支持 Streamable HTTP 的初始化、工具枚举、调用、错误处理和会话释放。发现仅生成待确认候选。HTTP JSON 使用固定方法、路径及受约束的参数。驱动先检查协议响应，网关再按输出 Schema 校验。文本不能冒充结构化结果。
- **探测**。管理端仅发起无副作用的探测。按账户、资源、执行端和入口版本保存 UNKNOWN、READY、UNREACHABLE、AUTH_FAILED 与时间，丢弃过期探测回写。连接池还须区分实际目标、协议和凭据版本。变更、撤销、取消或超时后释放对应资源。
- **边界**。M2 通过内部测试调用验证协议，不开放绕过网关的业务调用端点。现有设备命令继续走原通道。需要本地许可或服务端不可达时明确返回不可用，后续再接入受控委托。

## 6. M3 统一调用契约

### 6.1 接口兼容

以下路径均相对 `/api/v1`。管理操作要求配置权限，发布、执行和审批分别鉴权。

| 阶段 | 方法与路径 | 行为 |
|---|---|---|
| M1 | POST、GET `/resource-definitions` 和 `/capability-definitions` | 创建版本、按键与版本分页查询 |
| M1 | POST、GET `/resources`，GET、PATCH、DELETE `/resources/{id}` | 建草稿、筛选、详情、改配置或状态、归档 |
| M1 | PUT `/resources/{id}/access-binding`，PUT、DELETE `/resources/{id}/capabilities/{capabilityId}` | 替换入口、维护操作绑定，使用 If-Match，返回新 revision |
| M2 | POST `/resources/{id}/probe` | 返回当前执行位置的健康结果和时间 |
| M3 | GET `/resources/{id}/capabilities` | 返回获准调用的资源能力，隐藏连接信息 |
| M3 | POST `/invocations`，GET `/invocations/{invocationId}` | 提交或查询账户内调用，映射同一网关回执 |

保留现有 GET `/capabilities` 和 POST `/capabilities/{id}/invoke` 的内置工具语义。采用资源子路径，避免旧控制器忽略 resourceId 后返回无关工具。无效配置或输入返回 400，无权操作返回 403，跨账户对象按 404，版本、引用或幂等冲突返回 409。

Spring AI 的 `capability_search` 按账户、会话和任务权限过滤，沿用目录数量上限 50，返回资源 ID、能力键与版本、用途、风险和输入契约。多个候选无法消歧时请求用户选择。`capability_invoke` 与 HTTP 共用调用服务，示例请求如下。

```json
{"invocationId":"inv-001","resourceId":"42","capability":"orders.list@1","input":{"status":"pending"}}
```

成功响应示例使用[资源设计中的模拟服务](Babata-Resource-Design.md#42-完整的登记示例)。

```json
{"invocationId":"inv-001","resourceId":"42","status":"SUCCEEDED","output":{"ids":["O-1"]},"traceId":"tr-001"}
```

### 6.2 调用与故障处理

1. 根据可信主体解析资源与具体能力，取账户授权、任务约束、执行者许可和资源策略的交集。复核输入、绑定、发布修订和预算。资源 READ 仍需授权，不继承同名内置工具的默认权利。WRITE 或高风险动作必须有有效审批，否则等待或拒绝。审批固定目标、参数摘要、版本和期限，模型不能自行批准。
2. HTTP 的 invocationId 映射到账户内带命名空间的 operationKey。模型回调由宿主根据持久工具调用标识生成，任务沿用逻辑步骤操作键。先按账户和操作键查已有记录，核验读取权限及原请求摘要，同请求返回原状态，不以最新目标重新执行。不同请求同键报冲突。并发首次提交依靠数据库唯一约束裁决。
3. 复用 gateway_call 作为唯一调用记录，补充主体、资源、能力定义、资源版本、traceId、耗时和错误码。保留原发布 revision 的含义。短事务内锁定调用、核验审批并扣减额度，只有成功推进到 DISPATCHING 的请求可投递。事务外在发送前再次核验活动状态和冻结绑定。撤权阻止后续投递，已发出的操作单独追踪。
4. 限制并发、时长和响应大小。成功输出按契约交付，超限可转入受控资产存储，否则返回 RESULT_TOO_LARGE。区分 RESOURCE_DISABLED、ACCESS_DENIED、INVALID_INPUT、DRIVER_UNAVAILABLE、UNSUPPORTED_ACCESS_MODE、UNREACHABLE、AUTH_FAILED、TIMEOUT、INVALID_OUTPUT。调用载荷与结果按账户受控保存，审计日志仅含必要元数据。
5. 可能已产生副作用时，超时、断线、无效回执或投递后进程崩溃均按 UNKNOWN_EFFECT 处理。优先按原操作号查询，无法核实则等待人工对账。取消请求不代表操作已撤回。只读重试仍受原预算和最新授权限制。事件重放只能恢复视图，不能触发重复执行。

## 7. 上线顺序与验收

采用追加迁移和分阶段开放。先在数据库副本验证空库、升级和重复启动，保留旧工具、发布、任务和未决调用。无需将已有设备或 Provider 批量转换为资源。若同一外部操作从旧通道迁入，先暂停旧派发，核对在途回执，再显式建立映射和新授权，禁止双发。

| 阶段 | 独立交付与通过条件 |
|---|---|
| M1 | 从空库创建两种复用同一驱动的定义，登记、绑定、启用、筛选、禁用、归档。离线验证非法 Schema、跨账户引用、过期版本、并发替换及删除限制。无设备、MCP 服务或 VPN 依赖 |
| M2 | 两个本地模拟服务分别验证订单 MCP 与固定 GET `/state` 温度读取。覆盖同主机不同端口和路径、两种执行上下文隔离、地址变更、认证失败、超时、未知操作和输出不符 |
| M3 | 两个账户通过 HTTP、ToolCallback 和持久任务验证发现、审批、撤权、并发重放、额度只扣一次、迁址拒绝旧审批、重启后未知结果不补发。附可复现的真实测试服务操作说明，分列模拟与实测证据 |
| 平台回归 | 原工具、设备、会话和历史任务保持可用。按原设计第 7 节冻结构建后，用两个未参与开发的场景验证用户配置与 Babata 受权配置，覆盖离线执行、跨会话控制和交付证据。越权、误投、重复副作用均为零 |

实现阶段按 [README](../README.md) 使用 JDK 21、Maven 和 Docker，先运行 `mvn -pl capability,task,agent,conversation -am test`，再运行 `mvn clean verify` 和 `python3 scripts/check-core-package.py`。离线验收需提前缓存依赖与测试镜像。每阶段记录迁移版本、命令、结果及未验证项。

回退时先关闭资源新调用和相关触发器，保留原通道正常运行。导出并核对切换后的回执、额度、资产与未决操作。保留新增表和历史数据，旧版本无法识别的任务保持暂停。确认没有重复投递风险后才恢复调度。数据库恢复不能撤销已发生的外部操作。

## 8. 后续边界

**M4** 复用设备通道增加 DELEGATED、本地执行器、stdio MCP、硬件插件与本机许可。区分运行 Agent 的设备和实际提供资源的设备。异步、流式和租约单独定义恢复协议，断线时不得静默切换执行端。

**M5** 已互通网络继续 DIRECT。确有地址重叠需求时再验证 ROUTED、独立 NetworkProvider 和 EasyTier。按用户网络、站点和真实地址隔离映射，按引用计数维护。用两个重叠站点验证目标、端口隔离、证书、撤销和重启恢复。未验证的映射禁用，禁止回退到歧义地址。M1–M3 不引入网关必填字段、网络守护进程或管理员网络权限。
