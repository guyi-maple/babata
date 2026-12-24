# M3 统一资源调用与验收

对应 [设计方案第 6 节](design.md#6-m3-统一调用契约)。沿用 [M1 登记](m1-acceptance.md) 和 [M2 执行端配置](m2-acceptance.md)。以下接口路径均相对 `/api/v1`。组合部署由任务网关统一执行。分离部署在任务服务配置目标白名单，会话服务通过 Task SDK 转发用户令牌和服务凭据。

## 从登记到调用

资源启用后，在 `GET /capabilities/search?q=资源名` 中核对 RESOURCE 候选。管理员应确认真实目标、输入输出契约、操作副作用与风险。尤其要核对 MCP 工具的实际语义，平台不根据工具名推断它是否只读。用已有 `POST /capabilities/publications` 发布该候选的 ref 和 binding，初次 revision 为 0，quota 为 1 到 10000。资源 revision 与发布 revision 分别维护。

| 接口 | 用途 |
|---|---|
| GET /resources/{id}/capabilities | 仅列出启用、已发布、绑定有效且仍有额度的操作 |
| POST /invocations | 仅接受 invocationId、resourceId、capability 和 input，提交或重放 |
| GET /invocations/{invocationId} | 读取本人回执，不会重新投递 |
| GET /capabilities/calls/{callId} | 用户核对冻结的输入、引用、摘要和期限 |
| POST /capabilities/calls/{callId}/decision | 使用原 digest 和 approved 确认或拒绝 |
| POST /capabilities/calls/{callId}/cancel | 取消等待中的审批，或请求停止在途操作 |

调用 ID 使用 1–110 个英文字母、数字、下划线、短横线或点，首字符不能为点，`ai-` 前缀保留给工具宿主。同账户同 ID 只能关联一组目标和输入。重复提交返回原回执，冲突返回 409。参数非法返回 400，未发布或无额度返回 403，跨账户对象返回 404。业务已登记后看响应中的 status 和 errorCode。回执中的 callId 对应网关记录，traceId 用于关联排查。

## 使用实际测试服务

准备独立测试账户和一个允许访问的只读 HTTP JSON 服务。以下 Bash 示例以已有 Prometheus 测试实例的构建信息接口为例，需支持 HEAD 和 GET，GET 返回带 status、data 的对象。也可替换为契约相同的测试服务。请勿将非公开服务配置为所有账户均可直接探测的无认证入口。示例不携带凭据。如需 Bearer 认证，按 M2 文档配置 HTTPS、版本别名和账户密钥。

1. 将下方示例 URL、数字 IP 替换为实际值。设置任务服务属性 `babata.resources.allowed-targets=http|http://192.0.2.10:9090/api/v1/status/buildinfo|192.0.2.10|`，重启测试应用。使用独立空库或新的测试账户，避免定义键冲突。
2. 准备 curl、jq，设置 BASE 为任务服务根路径（含 /api/v1）、TOKEN 为登录令牌、TARGET 为上一步的完整 URL。脚本登记一个只读实例，发布两次额度并调用一次。检查响应的 traceId、output 和剩余额度。

```bash
set -euo pipefail
request() {
  curl -fsS -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' "$@"
}
type=$(request "$BASE/resource-definitions" -d '{
  "typeKey":"verify.http","version":1,"configSchema":{"type":"object"},"allowedDrivers":["http"]
}' | jq -er .id)
cap=$(request "$BASE/capability-definitions" -d '{
  "capabilityKey":"verify.build","version":1,"description":"读取测试服务构建信息",
  "effect":"READ","risk":"LOW","inputSchema":{"type":"object","additionalProperties":false},
  "outputSchema":{"type":"object","required":["status","data"]}
}' | jq -er .id)
draft=$(request "$BASE/resources" -d "$(jq -nc --arg id "$type" '{definitionId:$id,name:"verify-server"}')")
id=$(jq -er .id <<<"$draft")
url="$BASE/resources/$id"
rev=$(jq -er .revision <<<"$draft")
change_resource() {
  local result
  result=$(request -H "If-Match: \"$rev\"" "$@")
  rev=$(jq -er .revision <<<"$result")
}
change_resource -X PUT "$url/access-binding" -d "$(jq -nc --arg url "$TARGET" \
  '{mode:"DIRECT",driverKey:"http",endpoint:{url:$url}}')"
change_resource -X PUT "$url/capabilities/$cap" -d '{"operation":"GET","mapping":{}}'
change_resource -X PATCH "$url" -d '{"state":"ENABLED"}'
request -X POST "$url/probe" | jq -e '.status=="READY"'
ref="resource/$id/verify.build@1"
grant=$(request "$BASE/capabilities/search?q=verify.build" | jq -ec --arg ref "$ref" \
  '.[] | select(.ref==$ref) | {ref,binding,revision:0,enabled:true,quota:2}')
request "$BASE/capabilities/publications" -d "$grant"
request "$url/capabilities" | jq .
body=$(jq -nc --arg id "$id" '{resourceId:$id,invocationId:"check-001",capability:"verify.build@1",input:{}}')
request "$BASE/invocations" -d "$body" | jq -e 'select(.status=="SUCCEEDED")'
request "$BASE/invocations" -d "$body" | jq .
request "$BASE/invocations/check-001" | jq .
request "$BASE/capabilities/publications" | jq -e --arg ref "$ref" '.[] | select(.ref==$ref and .remaining==1)'
request "$BASE/capabilities/publications" -d "$(jq -c '.revision=1 | .enabled=false' <<<"$grant")"
change_resource -X PATCH "$url" -d '{"state":"DISABLED"}'
```

3. 如需验证审批，另建风险 HIGH 的只读能力并发布。首次提交应得到 WAITING_USER，用户通过 callId 查询原调用，核对输入、目标与 deadline 后再决定是否提交 `{"digest":"原摘要","approved":true}`。拒绝、过期、旧修订或重复确认都不应产生第二次调用。用第二个账户查询同一调用编号应返回 404。
4. 在独立测试服务的请求日志中确认同一调用只有一次业务 GET。若改用 MCP，按 M2 绑定 Streamable HTTP，映射契约字段并校验 structuredContent。工具枚举和会话释放与业务 tools/call 分开计数。

## 会话、持久任务与恢复

- 登录会话注入 `capability_search` 和 `capability_invoke`。搜索最多返回 50 个候选，每个候选的调用编号由宿主分配并绑定当前会话、目标、摘要及发布版本。调用时只提交该编号、资源 ID、能力键版本和输入。重试沿用同一编号，新的独立操作需重新搜索。多个目标不明确时先请用户选定。回调不提供审批、授权或配置工具。
- 持久任务及工作流 CALL 节点使用冻结的目标与逻辑步骤键。后台 Agent 不自动继承交互会话的资源工具。高风险或写入步骤等待用户核对具体参数。禁用、撤权或更新入口后，重新发布不能使旧审批生效。
- 资源业务调用每个应用实例最多同时执行 16 个。响应超出 M2 限制返回 RESULT_TOO_LARGE。取消在途请求会尝试中止本地等待，已发生的外部副作用仍需对账。写操作断线、超时或结果不可信时记录 UNKNOWN_EFFECT，禁止自动重发。当前同步驱动没有外部状态查询协议，需依据 traceId、操作时间和上游记录人工核对。
- [006-resource-invocations.sql](../common/src/main/resources/db/changelog/changes/006-resource-invocations.sql) 在 gateway_call 追加审计字段，复用原账户操作键唯一约束。升级前备份库。回退前撤销发布、暂停相关触发器、停止新投递并核对未决回执。保留新增字段和历史记录。旧应用不接管资源任务，不同时运行两套派发器。

## 自动化验证

使用 JDK 21、Maven、Docker 兼容服务、本地 PostgreSQL 17 测试镜像和已缓存的依赖。

```sh
mvn -o -pl application -am test \
  '-Dtest=SecurityIntegrationTest#m3*+direct*Resource+resourceRegistryLifecycle,TaskMigrationTest,ArchitectureTest,SourceLayoutTest' \
  -Dsurefire.failIfNoSpecifiedTests=false
mvn -o clean verify
python3 scripts/check-core-package.py
```

测试覆盖两个账户的 HTTP 访问、并发幂等、额度耗尽、迁址、Spring AI 回调、独立会话 SDK、用户审批、自然语言委派、工作流节点、在途取消和回执丢失后新应用实例的查询与重放。网络由两个本地模拟服务提供，登录令牌由测试身份服务签发。

## 2026-12-24 验证记录

| 验证范围 | 结果 |
|---|---|
| 本地实测 | JDK 21、Podman 兼容套接字、临时 PostgreSQL 17，离线 clean verify 共 108 项，101 项通过，7 项既有外部环境用例跳过，0 失败，0 错误。13 个模块、Web、通用 Worker 和部署输入的打包检查通过 |
| 模拟上游 | m3HttpReplay、m3RemoteToolApproval、m3Task、m3Approval、m3Cancel、m3Callbacks 全部通过。使用实际 Spring AI 回调和独立应用上下文，验证下游已收单但断线后新实例不补发 |
| 未运行 | 上述外部测试服务示例仅检查 Bash 语法。未调用真实第三方服务、真实模型或生产凭据，未修改在用数据库，也未开展冻结版本后的跨领域验收 |
