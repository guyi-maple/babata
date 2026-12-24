# Babata 专项重构

以 [总体设计](design.md) 为准。前轮计划和验收记录见 Git 提交 96d1b9b。本轮直接更新空库基线，不迁移旧数据，不操作用户数据库。勾选表示已实现，最终验收单列。

## P0　权限和即时调用

- [x] DeviceTools、PublishedDeviceTools 统一按设备契约判断操作影响，普通助手不可绕过网关。验证点击前审批、拒绝和重复提交。
- [x] Babata 通过 Spring AI ToolCallback 在会话调用指定 ACP，确认后返回结果，不产生任务。显式后台委派仍走任务入口。
- [x] DelegationServiceImpl 将候选排序与完整引用鉴权分开。验证超过 20 个助手仍能选中指定设备。
- [x] 默认不向外部搜索站点发送数据。移除固定 Bing 实现，外部搜索由用户显式接入 MCP 或 HTTP。
- [x] 补充即时执行和权限回归。

## P1　清理

- [x] 移除无调用的 Repository 方法和 McpDriver 取名包装，保留 MCP SDK 及结构化结果。
- [x] 删除冗余检查点引用、优先级和对应 SQL、断言，按到期时间和编号取任务。

## P2　收缩业务范围

- [x] 移除独立配置、Skill、试运行、版本回滚与授权入口，保留正常 Agent 发布。
- [x] 删除 Codex 专用工程执行模式和工程提示词，保留通用 ACP。
- [x] 移除移动端工程、配对二维码和专用入口，浏览器契约下沉桌面客户端，服务端校验契约和回执。

## P3　简化编排

- [x] 删除团队、嵌套团队及独立授权。复用 AgentTools、AgentNodes 和显式工作流。
- [x] 删除动态规划与评估循环，自主判断交给 ChatClientAgent，固定流程保留 GraphAgent。
- [x] 清理多余执行限制、自动重试及主助手指令。保留防循环、超时、幂等和未知结果保护。

## P4　验收

- [x] 同步设计、使用说明、OpenAPI、设备协议、空库基线和测试。
- [x] Maven clean verify，核对跳过项、结构检查与数据库初始化。
- [x] 桌面 Worker、Web 构建、工作台、浏览器及端到端测试，记录环境限制。

## 验收记录

- 后端以临时 PostgreSQL 执行 mvn clean verify。75 项中 74 项通过，失败和错误均为 0。未配置 BABATA_LIVE_TEST，跳过 liveBabataDelegation。打包后 scripts/check-core-package.py 通过。
- immediateAcpSurvivesLargeCatalog 在 21 个普通助手和一个已发布 ACP 共存时验证即时审批、确认去重、无新增任务以及后台委派提案。deviceToolsFollowReportedCapabilities 验证普通助手读页面、点击等待审批、拒绝后无投递。declaredDeviceWaitsForApproval 验证输入防篡改和确认去重。
- 原有配置、团队、动态规划和专用工程模式的测试随功能移除。保留并回归固定图、并行汇合、审批恢复、授权变化、未知结果、租约回收和回执复用。步骤按照到期时间、编号领取，可安全重放的瞬时故障采用固定 1 秒间隔，保留截止时间和故障尝试保护。
- Web 工作台的 npm run build、npm run test:workbench 和 npm run test:browser 通过。
- 桌面 Worker 通过 go build ./...、go vet ./... 和 BABATA_BROWSER_TEST=1 go test -count=1 ./...。覆盖本机 CLI、HTTP、stdio MCP、ACP 子进程和 Chromium 操作。TestACPChild 仅由父用例启动，单独运行时跳过。无显示环境测试依赖 Linux 的 DISPLAY 与 WAYLAND_DISPLAY，在 macOS 跳过。
- 两份 OpenAPI 和设备 JSON Schema 共 116 处内部引用均可解析。两份设备消息示例通过 JSON Schema 校验。当前仅交付桌面客户端，使用新库并同步更新桌面 Worker。旧工程模式配置包含已移除的字段时会被拒绝，请按通用 ACP 契约重新配置可信程序。
- 独立运行 mvn test -Dtest=StudioE2eIT。临时 PostgreSQL、Keycloak 与脚本模型下，6 个 Playwright 场景全部通过，覆盖登录、对话、任务、断线恢复、等待重启、并行汇总、审批取消和账户隔离。git diff --check 通过。
