# P3 设备协议与求职模拟

[HTTP 契约](api.openapi.yaml) · [WSS Schema](v1.schema.json) · [双端命令样例](command.json) · [任务与审批](../run-control.openapi.yaml)

## 连接

工作台从 OIDC 会话签发五分钟单次票据。本机确认用途和设备名后通过 HTTPS 兑换。访问凭据只能用于一次 HELLO，连接最长 15 分钟，客户端随后使用系统凭据库中的刷新凭据轮换并重连。数据库只保存凭据摘要。轮换响应丢失或撤销后应重新配对。不得记录票据、刷新凭据、HELLO、截图或正文。生产入口必须终止 TLS 并转发 WebSocket Upgrade，后端仅向可信反向代理开放。本地联调允许回环 HTTP/WS。

设备主动连接 `/api/v1/device-ws`。单帧不超过 65536 字节，每秒最多 32 帧。所有帧包含 UTC 时间、协议版本 1、十进制设备 ID、UUID 消息号和载荷。首帧 connectionId 为空，后续帧绑定 WELCOME 中的 UUID。连接断开后按 1、2、4、8、16、30 秒上限退避。心跳由 `babata.devices.heartbeat` 控制，默认 15 秒，`babata.devices.offline` 默认 45 秒。客户端可用 `-tag` 设置用途标签，任务固定设备 ID 和创建时的标签。设备声明与用户批准分开保存，客户端无法自行扩大能力。

|方向|消息|持久化与恢复|
|---|---|---|
|设备到平台|HELLO、CAPABILITIES_UPDATED|声明 browser.recruitment.mock@1。cursor 为 WAL 表示按本地命令日志恢复|
|平台到设备|WELCOME|下发当前连接和心跳配置，替换旧会话|
|双向|PING、PONG|更新在线状态，旧连接不能续期|
|平台到设备|COMMAND|一次运行一条命令，runId 同时预留为 invocationId，commandId 独立生成，重连递增 fenceToken|
|设备到平台|COMMAND_ACK、COMMAND_PROGRESS|本机落盘后确认。运行中可进入 TAKEOVER 等待本机确认|
|设备到平台|EVENT、COMMAND_RESULT|HR 消息按外部 ID 去重，结果按命令写入 Inbox 并结算原步骤|
|平台到设备|EVENT_ACK、CANCEL|事务提交后确认，取消中断当前子进程。失联时不能保证已发生的动作可撤回|

## 命令状态

|当前|事件|后续|
|---|---|---|
|QUEUED|设备在线、授权有效且设备空闲|SENT，离线保留原等待至截止|
|SENT|本机原子写入 WAL 后确认|ACKED|
|ACKED、RUNNING、TAKEOVER|执行、接管、恢复|RUNNING、TAKEOVER 或终态|
|已派发且重连|读取可重放，写入只查询回执|读取重新 SENT，写入 UNKNOWN_EFFECT|
|UNKNOWN_EFFECT|找到同业务键、同目标和同正文的回执|SUCCEEDED；到期仍未知则 UNCONFIRMED，保留 UNKNOWN_EFFECT 原因|
|未完成|撤权、取消、过期或失败|CANCELLED、FAILED 或 UNCONFIRMED，迟到结果不改写终态|

COMMAND 的 action 仅允许 scan、send、receipt。站点固定为 `https://recruitment.invalid`，账号 demo，浏览器在独立上下文拦截并本地响应全部请求。页面操作使用受限的导航、快照、定位、取文、输入和点击，未开放远程脚本、系统 Shell、浏览器调试端口或通用网页控制。首次授权有效 30 天且最多调用 1000 次，写入仍须逐次确认。单个命令最多等待 15 分钟，超过计划停止时间提前结束。

## 演示与故障复现

1. 启动数据库、OIDC、后端及工作台，按根目录 README 构建客户端。设备中心生成配对码，终端逐行输入名称、配对码、YES。确认在线后点击「授权模拟站点」。
2. 在「求职模拟」选择设备与合成简历，默认只生成草稿。需要演示写入时在创建前选择「逐次审批模拟发送」。每天按上海时区统计新增岗位、消息和送审次数，触发间隔为零时仅手动搜索。定时模式跳过重入及暂停期间的触发。
3. 默认返回三个唯一岗位和两条唯一消息。岗位与消息按账户及单一模拟站点外部 ID 去重，重复搜索沿用首次记录。要从头复现请使用新的隔离测试账户。修改草稿再送审时原审批失效。审批中心核对目标、简历、正文后批准，模拟回执仅保存在本机。拒绝或过期不会调用发送。
4. 选择「本机接管」后在可见浏览器点击完成模拟登录，或取消任务。选择「限流后恢复」模拟一次 429 后等待一秒。选择「恶意网页」验证 BLOCKED_ORIGIN。选择「发送后丢失回执」后批准一次，客户端重连只查询已生成的回执。选择「搜索失败」验证失败状态。
5. 在任务中心查看运行和步骤。停止计划取消未完成的运行，撤销设备会使原凭据失效。浏览器或机器断电后，只能根据已确认记录判断写入是否完成。未确认写入不可重新送审。

仅在本地运行合成场景。个人事实缺失时生成待人工补充的固定提示，不调用外部招聘网站、真实 HR 或付费模型。桌面首版面向 Linux 图形会话，未提供 Android 或多网关路由。

## P4 手机会议

手机用同一套票据、刷新和 WSS 协议，声明唯一能力 `meeting.record@1`。首次授权走 `allow-recording`，桌面端的 `allow` 不能授予录音权限。已授权设备不能切换能力类型。参见[命令样例](record.json)、[设备接口](api.openapi.yaml)和[客户端](../../clients/android-worker/README.md)。

|事件|本机动作|服务端状态|
|---|---|---|
|COMMAND record|核对能力、来源、设备、连接，落盘后发送 COMMAND_ACK|REQUESTED|
|COMMAND_PROGRESS USER_ACTION_REQUIRED|展示处理范围、保留时间和参与者确认，等待用户操作|USER_ACTION_REQUIRED|
|COMMAND_PROGRESS RECORDING|前台服务启动通知和停止入口|RECORDING|
|拒绝、取消或采集失败|删除本机文件，COMMAND_RESULT 只允许 CANCELLED 或 FAILED|CANCELLED 或 FAILED|
|停止或选取文件|COMMAND_PROGRESS UPLOADING，分片上传|UPLOADING|
|complete|收到 artifactId 后清除本机文件|资产 READY，与 Outbox、命令回执、ASR 进度同事务提交|
|分段转写、生成纪要|无需保持设备连接|ASR → NOTES → REVIEW|
|用户编辑、送审和批准|审批绑定完整正文及目录|PENDING → PUBLISH → PUBLISHING → PUBLISHED|
|审批拒绝、过期或内容变更|旧审批不可复用|回到 REVIEW 或生成新审批|
|写入回执丢失|先人工核查目标目录，再提供文档 ID 读取原文比对|UNKNOWN_EFFECT，禁止自动重发|

每个 ACK、进度和结果都携带 commandId、fenceToken 和 recordingId。重连保留 commandId 和 recordingId，使用新 connectionId 及服务端递增的 fenceToken。连接标识作为上传会话凭据，禁止记录原始帧或请求头。上传请求示例如下，使用 `POST /api/v1/device-upload` 和 `X-Device-Session`。示例摘要仅说明格式。

```json
{"action":"prepare","commandId":"102","deviceId":"101","recordingId":"104","fenceToken":1,
 "size":320044,"sha256":"0000000000000000000000000000000000000000000000000000000000000000",
 "start":"2026-12-23T02:01:00Z","end":"2026-12-23T02:01:10Z"}
```

按响应中的 partSize 分片，向 missing 中的短期地址逐一 PUT 原始字节。签名五分钟有效，断网或过期后用原文件重新 prepare。把 action 改为 complete 提交校验，校验不通过时重新申请。相同会话重复完成返回原 artifactId。取消可发送 abort。服务端每次复核设备、命令、运行、授权和截止时间。音频通过私有存储传输，禁止放入 WSS、模型提示或事件正文。
