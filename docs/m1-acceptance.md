# M1 资源登记与离线验收

对应 [资源接入设计](design.md#4-m1-资源登记与版本一致性)。本阶段仅开放管理接口。登录用户管理自己账户下的配置，任务身份没有管理权。资源启用只表示静态校验通过。管理详情中的 `publication` 为 `UNPUBLISHED`，旧工具目录保持原样。

## 复现测试

使用 JDK 21、Maven、可用的 Docker 兼容服务和缓存的 PostgreSQL 17 测试镜像。首次使用前缓存 Maven 依赖及 Testcontainers 辅助镜像。测试用独立临时数据库、本地模拟身份服务和测试驱动，不访问登记地址，不要求设备、MCP、VPN 或 Compose。

```sh
mvn -o -pl application -am test \
  '-Dtest=ResourceValidationTest,SecurityIntegrationTest#resourceRegistryLifecycle,TaskMigrationTest,ArchitectureTest,SourceLayoutTest' \
  -Dsurefire.failIfNoSpecifiedTests=false
mvn -o clean verify
python3 scripts/check-core-package.py
```

- `ResourceValidationTest` 检查配置错误路径、字段重命名、常量、冲突和禁止覆盖的目标。
- `TaskMigrationTest` 从基线写入已有账户，追加迁移、重复启动并验证五个实体的映射和空表。
- `SecurityIntegrationTest.resourceRegistryLifecycle` 使用真实 HTTP 请求、两个账户、两种资源类型和同一个 `ResourceDriverFixture`，验证重复版本、跨账户访问、绑定、未知驱动、并发替换、筛选、回滚和归档。测试中 `offline.invalid` 仅用于存储，驱动只接受 READ 的 read 操作。

## 管理调用示例

在隔离测试账户中设置 `BASE` 为服务的 API 根路径（含 `/api/v1`），`TOKEN` 为登录令牌。下列 Bash 示例使用 curl 和 jq。定义按键与版本唯一，重复创建会返回 409。示例中的 fixture 仅由集成测试装配。普通 M1 部署可运行到草稿检查，若未安装驱动，启用会返回 400 并保留原修订。

```bash
set -euo pipefail
request() {
  curl -fsS -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' "$@"
}
type_id=$(request "$BASE/resource-definitions" -d '{
  "typeKey":"test.first","version":1,"allowedDrivers":["fixture"],
  "configSchema":{"type":"object","required":["size"],"properties":{"size":{"type":"integer"}}}
}' | jq -er .id)
cap_id=$(request "$BASE/capability-definitions" -d '{
  "capabilityKey":"test.read","version":1,"description":"只读","effect":"READ","risk":"LOW",
  "inputSchema":{"type":"object"},"outputSchema":{"type":"object"}
}' | jq -er .id)
draft=$(request "$BASE/resources" -d "$(jq -nc --arg id "$type_id" \
  '{definitionId:$id,name:"lab",labels:{site:"lab"},config:{size:1}}')")
url="$BASE/resources/$(jq -er .id <<<"$draft")"
revision=$(jq -er .revision <<<"$draft")
change_resource() {
  local result
  result=$(request -H "If-Match: \"$revision\"" "$@")
  revision=$(jq -er .revision <<<"$result")
}
change_resource -X PUT "$url/access-binding" -d '{
  "mode":"DIRECT","driverKey":"fixture","endpoint":{"url":"https://offline.invalid/state"}
}'
change_resource -X PUT "$url/capabilities/$cap_id" -d '{"operation":"read","mapping":{}}'
request "$url" | jq .
request "$BASE/resources?label.site=lab&typeKey=test.first&capabilityId=$cap_id" | jq .
# 以下步骤要求安装兼容驱动，自动化测试覆盖完整路径。
change_resource -X PATCH "$url" -d '{"state":"ENABLED"}'
change_resource -X PATCH "$url" -d '{"state":"DISABLED"}'
change_resource -X DELETE "$url/capabilities/$cap_id"
change_resource -X DELETE "$url"
```

## 接口约束与回退

- ID 使用字符串。定义创建即发布，不提供原地编辑或删除。版本为正整数，键至少含一个点。按 `typeKey` 或 `capabilityKey` 及 `version` 查询定义。分页使用 `limit`、`cursor` 和响应头 `X-Next-Cursor`。
- 配置、输入和输出采用自包含的 JSON Schema 2020-12 对象。M1 禁止引用（包括本地引用）与自定义标识。风险取 LOW、MEDIUM、HIGH，省略时为 HIGH。标签值为字符串。映射示例为 `{"rename":{"status":"state"},"constants":{"limit":5}}`，改名前字段必须在输入契约中声明。
- 入口只接受 DIRECT 的 HTTP(S) URL 和可选 transport。URL 不含用户信息、查询串或片段。认证材料只传 `credentialRef` 版本引用，不要在配置、映射或地址中填写密钥。驱动及凭据可用性在后续执行阶段复核。
- PATCH 支持 name、labels、config、state。标签和配置按对象整体替换。绑定 PUT、解绑 DELETE、PATCH 和归档 DELETE 都使用资源的最新 revision。冲突后重新读取详情并核对差异。删除最后一个启用操作前先禁用。归档终态仍可查询。
- Liquibase 在 003 之后追加 [004-resources.sql](../common/src/main/resources/db/changelog/changes/004-resources.sql)。升级前备份库。回退时停止管理写入，切回旧应用并保留新增表及 Liquibase 记录，不删除资源或改写历史变更集。M1 没有外部投递。

## 本次验证记录

2026-12-24 使用 JDK 21、Podman 兼容套接字与临时 PostgreSQL 17 执行 `mvn -o clean verify`，共 98 项，91 项通过，7 项既有外部环境测试跳过，失败与错误均为 0。M1 测试均已执行。运行 `python3 scripts/check-core-package.py` 通过 13 个模块、Web、通用 Worker 与部署输入检查。未连接真实资源，未对在用数据库执行迁移。实际协议调用与任务发布留给 M2、M3。
