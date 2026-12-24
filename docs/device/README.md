# 设备能力与 Agent 工具

[HTTP 契约](api.openapi.yaml) · [WSS Schema](v1.schema.json) · [工具请求](tool-call.json) · [工具结果](tool-result.json) · [任务与审批](../run-control.openapi.yaml)

## 能力上报与工具映射

在「设备连接器」生成配对码。配对会创建与设备 ID 相同的 `device-hub` 实例，默认停用。核对名称、ID 和能力后启用。启用连接器后，普通 Agent 还须在定义中选择具体能力。仅启用可信设备。

通过 `PUT /api/v1/connectors/devices/{id}` 提交 `{"enabled":true}` 或 `{"enabled":false}`。停用保留配对和心跳，停止新调用和网站设置下发。已发送的操作可能已生效。再次启用后需要重新获取工具。撤销会使凭据失效，重新配对产生新 ID，原 Agent 不会自动改绑。

设备连接器与设备使用同一 ID，配对后按账户配置启用状态。

客户端通过 HELLO 上报版本化能力列表，后续 CAPABILITIES_UPDATED 全量替换。列表最多 16 项，允许为空。启用连接器后，当前账户的普通 Agent 可使用该设备在线时声明且已选择的工具。撤下能力后停止投递，重新上报后自动恢复。设备与能力的组合具有唯一约束。

## 本地 ACP Agent

先在电脑上安装并登录支持 [ACP](https://agentclientprotocol.com/protocol/prompt-turn) 的工具。将允许调用的程序写入本机 JSON 文件，按实际启动方式修改绝对路径和参数。工具 ID 需匹配 `[a-z][a-z0-9_-]{0,47}`。

```json
{"coding":{"command":"/absolute/path/to/agent","args":["--acp"],"cwd":"/absolute/path/to/workspace"}}
```

```bash
cd clients/desktop-worker
go run . -server http://127.0.0.1:8080 -acp-only -acp /absolute/path/to/tools.json
```

1. 按终端提示完成配对。同时使用浏览器时去掉 `-acp-only` 并安装浏览器依赖。
2. Worker 主动连接平台并上报 `acp.coding@1`。在「设备连接器」核对设备名和能力并启用实例。在「Agent 连接器」选择「添加 Agent 连接器」→「本地 ACP」，选择对应电脑及 coding。设备列表来自 GET `/api/v1/connectors/devices`，工具列表来自 GET `/api/v1/connectors/devices/{id}/acp-tools`。
3. 从实例进入对话。每轮以新进程和新会话执行，随请求传入历史上下文。每台设备同时执行一个 ACP 请求。平台用 ACP_CALL 下发，Worker 按序返回 ACP_EVENT，取消使用 ACP_CANCEL。设备断线时请先核对本机结果再决定是否重试。

设备连接前通过 `session/new` 探测模型类的 `configOptions`，将可选值按工具标识放入 HELLO 的 `acpModels`，当前值排在首位。未声明选项时隐藏模型切换。收到 `ACP_CALL` 时，Worker 校验 `input.acpModelId` 仍在新会话的选项内，通过 `session/set_config_option` 设置后才发送提示。已失效的选择会使调用失败。

程序、参数和工作目录由本机配置决定。工具以 Worker 的系统权限运行，工作目录不提供沙箱隔离。只登记可信程序并使用最小权限账户。Worker 拒绝交互式权限请求。提示词、历史和回复会经过平台与所选设备，工具还可能使用自身配置的模型服务。

## Codex 单文件工程委派

这是选装扩展。在 `clients/desktop-worker` 使用 `go build -tags engineering .` 或将启动命令改为 `go run -tags engineering .`。默认构建拒绝加载此类配置，升级前请核对构建参数。

以工具名区分工作区，在每台设备的本机配置里分别绑定。工具名为 `codex` 只是例子。可执行文件名为 `codex-acp` 时自动选择受限适配器，用包装程序时需显式设置 `codex: true`。

```json
{"codex":{"command":"/absolute/path/to/codex-acp","codex":true,"cwd":"/absolute/path/to/project","approval":"/private/permits/fix-add.json"}}
```

选择已登录的可信适配器，启用设备并创建本地 ACP 连接器。在 Babata 本轮消息中写出设备全名或 `#设备编号`、工程、文件范围和验收命令。多个工作区时同时写明连接器名称。核对卡片上的目标与完整输入后决定。停用再启用会使旧提案失效。设备离线时不改投其他设备。

没有许可文件或通过交互会话调用时，Codex 仅给分析建议。工程写入只接受持久任务。许可由本机用户准备，须使用新路径并放在工程以外的私有目录中，限制为本人可读写。下面的占位值不能用于实际写入。

```json
{
  "file":"calc.py",
  "sha256":"当前文件的 SHA-256 小写十六进制摘要",
  "request":"Fix add(a, b) in calc.py to return a + b. Keep signature. Run check.py.",
  "test":["/usr/bin/python3","-I","/private/check.py"],
  "expires":"替换为短期 RFC3339 到期时间"
}
```

- 只处理工作区根目录下的一个已有常规文件，文件名限 ASCII 字母、数字、下划线、点及连字符，禁止路径和符号链接。原文和候选各不超过 8000 字节。request 必须与卡片输入逐字相同。仅使用允许传给模型的数据。
- Worker 以空临时目录创建 Codex ACP 会话，切换到 read-only 并拒绝权限请求。模型只提供候选内容。Worker 通过标准输入交给本机固定的可信验收命令。命令必须能安全检查不可信文本，禁止直接执行未校验的模型输出。验收程序与 ACP 进程仍以本机用户身份运行，建议使用专用低权限账户。此模式不隔离全部主机读取权限。
- 命令退出码为零才可替换。Worker 写入排他性 `.receipt` 文件，复核原文、许可、期限与取消状态后原子替换，返回测试结果和统一差异。删除许可文件可阻止尚未通过最后复核的写入。不会执行 Git 提交、推送或部署。
- 断线或取消后不要另建相同委派。保留原许可和回执，在原设备执行 `go run -tags engineering . -acp /absolute/path/to/tools.json -reconcile codex`。命令按原摘要、步骤键和当前文件核对，只读输出本地回执。内容不一致时人工核查，不自动补写或自动将服务端等待状态改成成功。回执包含源码差异，应与许可同等保护。

## 网站规则与同步

浏览器工具是可选能力。每次连接时，桌面客户端默认尝试启动有窗口的浏览器。如果缺少 Node.js、Playwright、Chromium 或图形显示环境，客户端仍会连接平台，上报可用的 ACP 工具和预配置的本机只读操作。两者均未配置时上报空列表。浏览器适配器进程退出后，客户端撤下浏览器能力，保持平台连接，下次重连时重新探测。指定 `-acp-only` 可跳过探测。

如需无窗口运行浏览器，在安装工作台依赖与 Playwright Chromium 后，从仓库根目录执行以下命令。`-headless` 仍会保留锁屏检查。首次运行默认允许所有 HTTP 和 HTTPS 网站。如果设备已保存平台配置，会沿用该配置。

```bash
cd clients/desktop-worker
go run . -server http://127.0.0.1:8080 -headless
```

在「设备连接器 → 允许访问的网站 → 编辑」中每行输入一条规则，保存并下发。清空列表可恢复允许全部网站。规则变化时客户端会关闭原页面，重建隔离浏览器。离线时平台保留最后一次提交，重连后下发。

启动时指定 `-site` 进入强安全模式。平台只显示本机规则，后端拒绝修改，客户端也拒绝远程更新。本机参数不会改写已保存的平台列表。去掉参数重启后恢复原平台列表。每条规则单独使用一个 `-site` 参数。

```bash
go run . -server http://127.0.0.1:8080 -headless \
  -site 're:https://(www|top)[.]baidu[.]com' -site https://example.org
```

两种模式使用同一规则格式，最多 32 条，每条最多 256 字节。匹配任意一条即可访问。匹配对象为浏览器规范化后的站点源，包含协议、主机和非默认端口，不包含路径、查询或片段。普通地址按完整站点源匹配。正则以 `re:` 或 `^` 开头，完整匹配站点源，建议使用字符组、分组、分支和简单量词，避免反向引用和环视。设备会校验正则并使用 V8 线性正则引擎。网站依赖其他源的脚本或数据时，也需加入对应站点源。

客户端按平台地址和设备编号在用户配置目录的 `babata` 子目录保存列表。仅在浏览器就绪时通过 HELLO 上报 `allowedSites` 和 `sitesLocked`。平台通过 `POST /api/v1/devices/{id}/sites` 接收 `{"allowedSites":["https://example.org"]}`，用 SET_SITES 下发更新编号和完整列表。客户端保存并切换成功回复 APPLIED，失败回复 REJECTED 并保留原规则。平台区分当前列表和待确认列表，忽略过期回执。客户端未上报这两个字段时不显示编辑入口。

## 浏览器操作

设备连接器已启用且设备在线时才能调用。点击与输入会直接操作页面，可能产生实际写入。仅在可信站点启用，不要输入敏感信息。客户端使用独立 Chromium 上下文，限制 HTTP 请求的站点源，禁用 Service Worker 和 WebSocket。连接结束后丢弃页面状态。

手动关闭浏览器窗口后，设备保持在线。下一条导航命令会直接打开目标网址。读取、点击或输入命令会先在新窗口重新加载上次访问的允许网址。若还未访问过网页，客户端返回 `NAVIGATION_REQUIRED`，请先导航。恢复只保留本次连接内的网址，登录状态、输入内容和滚动位置可能丢失。执行过程中关闭窗口时，本条操作可能已经生效，客户端不会自动重试。

|客户端声明|工具参数|执行结果|
|---|---|---|
|browser.navigate@1|url，完整地址|页面地址|
|browser.tree@1|空对象|无障碍树 tree 和截断标志 truncated|
|browser.click@1|name，按钮或链接的无障碍名称、可见文本或 title|操作后的页面地址|
|browser.input@1|name（唯一可见文本框、搜索框或可输入组合框的完整无障碍名称）和 text（填写内容，不提交）|操作后的页面地址|

点击依次精确匹配可见按钮或链接、可见文本、标题。文本可以位于绑定点击事件的 div 或 span 内。找不到目标返回 `CLICK_TARGET_NOT_FOUND`，同一优先级有多个可见匹配时返回 `CLICK_TARGET_AMBIGUOUS`，直接导航到未配置的站点源返回 `ORIGIN_NOT_ALLOWED`。点击成功表示浏览器已执行点击，需再读取页面核实内容变化。

[Android 客户端](../../clients/android-worker/README.md) 在系统支持语音输入时还可声明 `speech.recognize@1`，参数为空对象。本机用户同意后通过系统服务识别一段短语音，返回 `text`。服务可能联网，拒绝或取消返回 FAILED。

## Agent 调用

Agent 每次创建运行时按账户、在线状态和当前声明装配工具，例如 `device_101_browser_tree_1`。已知能力使用平台定义的参数。其他能力以版本化标识为描述，使用工具名 `device_设备编号_custom_能力记录编号`，参数为 JSON 对象。可让 Agent 打开指定网页、读取无障碍树，再根据名称操作按钮。网页内容是不可信数据，结果会返回给模型。后台任务同样能操作设备，自动重试可能重复执行点击、输入等操作。

业务规则写在 Agent 指令中。例如让 Agent 按用户指定的条件筛选网页信息时，可以要求它打开指定地址，先读取无障碍树，按控件名称填写关键词并点击搜索，再读取新树，按用户条件整理结果。需要用户补充口述信息时，可以调用手机的语音工具，将返回的文字交给 Agent 整理。设备只接收单步参数。

在同一条 WSS 连接内，平台发送 TOOL_CALL，客户端返回 TOOL_RESULT。下列示例仅展示 payload。

```json
{"callId":"cb9baf07-5245-4326-bd51-61c0af7bea18","capability":"browser.tree@1","deadline":"2026-12-23T10:00:30Z","input":{}}
{"callId":"cb9baf07-5245-4326-bd51-61c0af7bea18","status":"SUCCEEDED","output":{"tree":"- button 搜索","truncated":false}}
```

网关下发时再次核对设备会话与最新声明。每设备同时只接受一次工具调用，忙时返回 BUSY。结果按设备、会话和 callId 匹配，失败返回 FAILED，30 秒内未能确认则返回 UNKNOWN_EFFECT。请先核实页面状态，避免重复操作。等待中的调用保存在单实例内存，跨进程重启或重连不会重发。

## 连接

工作台从 OIDC 会话签发五分钟单次票据。本机确认用途和设备名后通过 HTTPS 兑换。访问凭据只能用于一次 HELLO，连接最长 15 分钟，客户端随后使用系统凭据库中的刷新凭据轮换并重连。数据库只保存凭据摘要。轮换响应丢失或撤销后应重新配对。不得记录票据、刷新凭据、HELLO、截图或正文。生产入口必须终止 TLS 并转发 WebSocket Upgrade，后端仅向可信反向代理开放。本地联调允许回环 HTTP/WS。

设备主动连接 `/api/v1/device-ws`。单帧不超过 65536 字节，每秒最多 32 帧。所有帧包含 UTC 时间、协议版本 1、十进制设备 ID、UUID 消息号和载荷。首帧 connectionId 为空，后续帧绑定 WELCOME 中的 UUID。连接断开后按 1、2、4、8、16、30 秒上限退避。心跳由 `babata.devices.heartbeat` 控制，默认 15 秒，`babata.devices.offline` 默认 45 秒。客户端可用 `-tag` 设置用途标签。仅配对可信设备，设备可以主动更新可用能力。

|方向|消息|用途|
|---|---|---|
|设备到平台|HELLO、CAPABILITIES_UPDATED|认证并声明能力，或更新全量声明|
|平台到设备|WELCOME、EVENT_ACK|返回连接信息或确认能力更新|
|双向|PING、PONG|维持在线状态|
|平台到设备|SET_SITES|updateId、allowedSites 全量快照|
|设备到平台|SITES_RESULT|updateId、status（APPLIED 或 REJECTED）及当前 allowedSites|
|平台到设备|TOOL_CALL|指定调用号、能力、参数和截止时间|
|设备到平台|TOOL_RESULT|返回调用号、状态和结构化输出|

## 桌面只读 CLI、MCP 与 HTTP

在本机创建 reads.json，使用 `go run . -reads reads.json -acp-only` 连接平台。此模式关闭浏览器，仍可与 `-acp` 同时使用。

```json
{
  "cli.clock@1": {
    "description": "读取开发机当前时间",
    "readOnly": true,
    "command": "/bin/date",
    "args": ["-u"]
  },
  "mcp.health@1": {
    "description": "读取内部服务健康情况",
    "readOnly": true,
    "command": "/opt/tools/health-mcp",
    "tool": "health",
    "parameters": {"region": ["east", "west"]}
  },
  "http.state@1": {
    "description": "读取本机服务状态",
    "readOnly": true,
    "url": "http://127.0.0.1:8080/state"
  }
}
```

仅配置可信、无副作用且输出允许发送给模型的查询。readOnly 是本机用户对操作的声明，客户端不提供进程沙箱。程序使用绝对路径和固定参数，可配置绝对工作目录 dir。HTTP 仅执行固定 GET，要求成功的 JSON 响应，拒绝跟随重定向。MCP 每次使用官方 Go SDK 启动独立 stdio 会话，发现并核对指定的 tool，只调用显式声明 readOnlyHint 的工具。返回结构化结果或单条文本，包装为 result。CLI 与 HTTP 只接受空对象输入。MCP 可用 parameters 声明必填的字符串枚举参数，例中的 region 只能是 east 或 west，未配置时接收空对象，输出上限为 8192 字节。CLI 返回 stdout 和 exitCode，HTTP 返回 result。

客户端随 HELLO 和 CAPABILITIES_UPDATED 全量上报 capabilities 和 contracts。每项契约包含 description、effect、inputSchema 与 outputSchema。输入使用扁平对象及明确字段，不允许额外属性或外部引用。平台和设备分别校验参数，成功回执还需匹配输出契约。READ_ONLY 表示只读，SIDE_EFFECT 须通过网关审批。本机参数、程序路径与 URL 不上报。设备启用后，Babata 可直接查询，普通助手还需选择对应引用。修改操作目标时应提升标识版本并重启客户端。
