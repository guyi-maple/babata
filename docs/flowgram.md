# FlowGram 原生画布与持久运行

工作室默认使用 [OpenAPI](run-control.openapi.yaml) 的原生 v2 文档。已有 v1 草稿可按原格式打开，保留节点引用和输入映射，不自动迁移。新增能力调用请从任务中心按账户目录选择。编辑器和执行进程均采用 1.0.16，参考 [FlowGram 源码](https://github.com/bytedance/flowgram.ai/tree/6b7c2ee/packages/runtime)。只存储画布无需运行 Node.js。

## 工作室操作

新建工作流包含开始、代码、结束三个节点。运行时在 `text` 中输入一段文字，示例脚本会去掉首尾空格。拖动端口决定执行顺序，在节点右侧选择参数来源。修改字段名或类型后，请检查下游引用和脚本。

| 节点 | 表单配置 |
| --- | --- |
| 开始 | 添加运行参数，填写字段名、数据类型、必填状态和用途。选择列表时还要指定元素类型。 |
| 代码 | 定义输入，编辑 JavaScript 函数 `async function main({ params })`，声明返回对象的输出字段。 |
| 条件 | 选择判断字段、比较方式和目标节点。按顺序匹配首条规则，未命中时走「否则」分支。 |
| 循环 | 选择列表，点击「编辑循环体」添加节点、配置参数和连线。通过「汇总结果」选择需要收集的字段。 |
| HTTP | 选择请求方法，配置地址、查询参数、请求头、请求体、超时与重试。结构化请求体通过添加属性生成。 |
| 大模型 | 设置模型名称、服务地址、非敏感代理凭据、温度、系统提示词和用户提示词。模型回答存入 `result`。 |
| 结束 | 添加返回字段，选择上游输出或填写固定值。 |

「保存草稿」允许暂时缺少参数。「校验并发布」检查节点参数和文档结构后冻结版本。「保存并校验输入」按草稿生成表单，提交后保存草稿并请求执行器校验。「运行已发布版本」按发布快照生成表单。运行时未启用时仍可保存和发布。

工作室保留特殊布局、自定义端口、平行边和自定义子图的原始结构。未支持的文档仅可保留，不提供原始 JSON 输入框。

### 可视化循环

1. 在开始节点添加列表参数，选择元素类型。连接循环节点，在「遍历列表」中选择这个参数。
2. 点击「编辑循环体」。默认路径从循环开始直达循环结束。在直达结束的节点后添加普通节点会自动插入路径，也可断开并拖动端口重新连接。循环体中可以继续添加循环。
3. 例如要过滤文本列表中的 `skip`，添加条件节点，判断字段选择「当前项」，比较方式选择「等于」，比较值填 `skip`。添加「跳过本轮」节点，将条件满足时的目标设为该节点，否则前往循环结束。
4. 在循环体内，当前序号从 0 开始。「跳过本轮」继续处理下一项，「结束循环」立即停止，两者都不汇总当前轮次。每个正常结束的分支都应产生所选汇总字段的值。
5. 直接保存草稿会保存所有层级。点击「返回上一级」配置汇总结果，默认 `results` 收集当前项。结束节点选择列表类型，引用循环的 `results` 即可返回过滤后的列表。旧草稿的代码节点保留在子画布中。

## 文档与版本

向 `POST /api/v1/workflows` 提交以下示例。将编辑器 `document.toJSON()` 结果整体放入 `document`。编辑器单独管理的视口、插件状态等放入 `editor`。JSONB 保留数组顺序和 JSON 数据结构，不保证对象键顺序或数字的文本格式。大整数标识请用字符串。不要把密钥写入文档、调试输入或节点输出，历史版本不可删除，调试报告包含变量值。

```json
{
  "name": "数字回显",
  "schemaVersion": 2,
  "layout": "free",
  "editor": {"zoom": 1},
  "document": {
    "nodes": [
      {"id":"start_0","type":"start","meta":{"position":{"x":0,"y":0}},
       "data":{"outputs":{"type":"object","properties":{"n":{"type":"number"}},"required":["n"]}}},
      {"id":"end_0","type":"end","meta":{"position":{"x":320,"y":0}},
       "data":{"inputs":{"type":"object","properties":{"n":{"type":"number"}}},
               "inputsValues":{"n":{"type":"ref","content":["start_0","n"]}}}}
    ],
    "edges": [{"sourceNodeID":"start_0","targetNodeID":"end_0"}]
  }
}
```

- 用 `GET /api/v1/workflows/{id}` 读取草稿。保存时向同一路径 PUT 完整正文，去掉 name，If-Match 取当前 version。草稿允许缺少连线。
- 用新的 If-Match 向 `/api/v1/workflows/{id}/publish` POST。发布检查画布结构、同层标识和端点，冻结 document 和 editor。按返回的 revision 从 `/api/v1/workflows/{id}/versions/{revision}` 读取历史快照。发布允许自定义节点，不保证可以调试。
- 自由布局保留数字或字符串端口、边数据、子画布 blocks 和 edges。固定布局用 `layout=fixed`，根文档只需 nodes。固定布局可以在正文顶层附带 `execution`，这是由对应节点注册表生成的自由布局执行图，含 nodes 和 edges。平台按 execution 执行并审批，不推测固定布局自定义块的语义。只有 document 的固定布局版本可存档，不能运行。自定义节点需提供对应执行器或先转换为原生节点。

## 启用运行时

Java 服务与执行进程设置相同的 `BABATA_FLOWGRAM_OWNER`（允许的本地账户十进制 ID，多个用逗号分隔）和 `BABATA_FLOWGRAM_TOKEN`（独立随机值，至少 32 个字符）。仅 Java 设置 `BABATA_FLOWGRAM_URL=http://127.0.0.1:4010`，开启现有任务轮询。未配置时只开放文档与版本操作。不要向浏览器提供运行时令牌。

执行进程使用 Node.js 24，设置 `BABATA_FLOWGRAM_DIRECTORY` 为持久私有目录，每个目录只运行一个进程。进程绑定回环地址，可用 PORT 修改端口。所有 Java 副本应连接同一执行进程及同一份日志。使用独立低权限账户，配置内存、CPU 和出口网络限制。生产密钥不要放入画布、请求参数和执行日志。

```sh
cd deploy/flowgram
npm ci --ignore-scripts
node --test server.test.mjs
node server.mjs
```

默认允许开始、结束、条件、循环、块起止、跳出、继续和代码。HTTP、LLM 需由管理员通过 `BABATA_FLOWGRAM_ORIGINS` 开通允许访问的来源（逗号分隔的协议、主机和端口）。运行时按变量展开后的实际请求地址核验来源，拒绝跳转。此设置由该执行进程的所有获准账户共享。应使用受控模型代理，原生 LLM 节点尚不使用 Babata Agent 的模型密钥和 Token 账本。

## 调用与审批

以下路径以 `/api/v1` 为前缀，沿用登录凭据。

1. GET `/flowgram/info` 查询 enabled 和 executors。POST `/flowgram/workflows/{id}/validate` 校验草稿，指定 revision 查询参数可校验快照。正文直接传输入对象，例如 `{"n":42}`。校验返回 valid 和可选的 errors。
2. POST `/workflows/{id}/runs` 运行最新版本，或 POST `/flowgram/workflows/{id}/versions/{revision}/runs` 指定版本。两者共享 Idempotency-Key，正文同上。返回 runId 和 statusUrl，指定版本接口额外返回与 runId 相同的 taskID。同键同参返回原运行，同键不同版本或输入返回 409。同一任务存在活跃运行时禁止重入。
3. 新运行处于 WAITING_USER。GET `/runs/{runId}/audit` 查看待批准的完整执行图和输入、目标版本、摘要、授权与审批标识。向 `/approvals/{id}/decision` POST `{"approved":true,"payloadHash":"审批摘要"}`，If-Match 使用审批 version。每次审批只授权一次完整图调用，包括可能的分支、循环和节点自身重试。拒绝、审批超时或撤权会阻止后续派发。
4. 调度器消费审批后进入 WAITING_EVENT。GET `/runs/{runId}` 查看平台状态，GET `/flowgram/task/report?taskID=…` 查看平台状态和最新原生节点报告。SUCCEEDED 后用 GET `/flowgram/task/result?taskID=…` 获取结构化输出。示例返回 `{"n":42}`。
5. 取消可 POST `/runs/{runId}/cancel` 或 PUT `/flowgram/task/cancel`，后者正文为 `{"taskID":"运行号"}`。平台取消后不再接受成功回执。已发送到外部的请求无法撤回。

## 恢复边界

每张原生图对应一个平台步骤。审批、授权、调用凭据、状态、检查点和原生报告保存在 PostgreSQL。执行器按账户和运行号先写入独占的接收记录，再启动线程，完成后原子替换为最终报告。平台接收确认后只查询原调用。Java 重启可继续对账，执行器重启可恢复已落盘的结果。若执行线程在完成前丢失，平台标记 FAILED 和 FLOWGRAM_UNCONFIRMED，需要核对外部副作用，不能直接按节点续跑。核对前不要换键重发。

运行从提交起限时一小时。FlowGram 与 Agent 通过同一调度门锁共享全局和账户并发配额，等待审批时不占用名额，首次派发至对账结束期间保留名额。Node 执行器自身最多并行五张图。冻结载荷上限 4,000,000 字节，报告上限 8 MiB。执行目录包含敏感报告，需按业务留存要求管理。运行和对账期间禁止清空目录。画布交互、撤销栈和实时协同不属于运行时。
