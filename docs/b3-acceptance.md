# B3 验收记录

2026-12-24，JDK 21、PostgreSQL 17 临时容器、Go 1.22.2、Node 24、Chromium。下文仅保留合成数据。未保存登录凭据、设备票据、真实简历、聊天原文或个人身份。

## AC-27 指定工程

测试 `SecurityIntegrationTest.b3CodexWorkers` 使用同一主机上的两个独立 Go 进程。两个 Worker 各自使用单次票据、独立设备 ID、WebSocket、临时 Git 工作区和本机许可，同名工具为 `acp.codex@1`。身份与主助手选择由测试夹具提供，工程候选由本机已登录的真实 Codex ACP 2.17.0 生成。只授权合成文件 calc.py。

|设备别名|收到 ACP_CALL|实际变化|验收|
|---|---:|---|---|
|office|1|calc.py 一行|本机 Python 检查通过，存在回执|
|home|0|原文不变|无回执|

```diff
--- a/calc.py
+++ b/calc.py
@@ -1,2 +1,2 @@
 def add(a, b):
-    return a - b
+    return a + b
```

验收程序先核对候选 AST 与指定加法函数一致，再测试 (1,2)、(-2,4)、(0,0)。实测 `python3 -I check.py` 返回 `3 passed`，退出码 0。目标仓库无 HEAD、无远程地址。重复确认返回原任务，额外启动被拒。两个物理主机、跨机网络和生产 TLS 不在本次验证范围内。

权限申请、会话取消、越界路径、符号链接、许可过期、验收失败、写入前撤销、丢失响应后的同键对账和外部修改冲突使用 Go 协议夹具验证。网关另外检查设备停用再启用后的版本冲突。断线场景通过丢弃原调用结果并禁用执行程序后读取回执模拟，未对真实 Codex 调用强制断网。

## AC-26 合成站持续任务

沿用 P3 的 recruitment.invalid / demo、岗位与会话表及浏览器路由隔离方式，按重庆样本调整两页数据。后台读取内置页面快照，浏览器测试用同一份数据构造离线页面。发送为 PostgreSQL 中与状态同事务的模拟回执，未向外部站点发请求。

- Java-v1，重庆后端，最低 15K，排除外包，上海时间 09:00 扫描，每日首次模拟沟通上限 1。两页 6 条记录去重为 5 个岗位。第一天联系 j1，j4 等待额度，第二天只新增 j4 的首次沟通。
- hr1 的 m1 仅回答简历已确认的开发方向。应用重新启动后重放 m1，仍只有一次扫描和一次消息运行。m2 薪资问题未决时 m3 面试消息返回 409，客户端需在决定后重投。旧版本不能批准，重复批准不重复发送。
- 撤销发送权限后 m3 没有回执。结束任务后新消息返回 409，再到期无新增运行。合计两轮扫描、三轮消息处理。跨账户读取返回 404。

## 招聘平台接入核查

目标为 BOSS 直聘求职者侧。核查日期 2026-12-24。公开资料检查未取得可以用于本项目的求职者岗位检索、消息订阅或代发授权，未登录求职账号，未使用站点内部接口。公开可见不构成自动使用许可。

|事项|核查结果|本次行为|
|---|---|---|
|岗位来源|未核实可供本项目使用的官方岗位批量接口或自动抓取授权|仅导入用户有权使用的脱敏岗位字段。无自动扫描|
|授权|[BossHi 访问凭证说明](https://histatic.zhipin.com/front/bosshi-mp-docs/service/token/intro.html)区分应用、租户和用户授权，没有提供本任务的求职者授权证明|不收集招聘账号密码、Cookie 或令牌|
|消息订阅|未核实可用的求职者 HR 消息订阅接口|由本人导入消息并提供岗位、会话和消息号|
|沟通与投递|[BossHi 调用示例](https://histatic.zhipin.com/front/bosshi-mp-docs/service/ready/apiCall/callProcess/callApi.html)涉及企业员工消息，无法据此授权求职者联系 HR|生成草稿、复制或人工接管。拒绝在导入模式批准发送，不向真实 HR 发送测试消息|
|业务回执|无经授权接入的真实回执来源|只记录人工接管，绝不标为已发|

`b3ImportOnly` 用脱敏样例验证重复导入只保留一份、匹配生成草稿、直接批准被拒、本人接管和导入后续消息。真实自动扫描、自动订阅、投递及回复均未验收。

## 复现

在仓库根目录使用 JDK 21 和可访问的 Docker。第一组使用测试夹具，最后一条命令需要已登录的 Codex ACP，会将合成文件发给模型并可能消耗额度。

```bash
mvn verify
(cd clients/desktop-worker && go vet ./... && BABATA_BROWSER_TEST=1 go test -race ./...)
(cd web-studio && npm run build && npm test && npm run test:browser && node --test tests/recruitment.test.mjs)
worker_dir=$(mktemp -d)
(cd clients/desktop-worker && go build -o "$worker_dir/worker" .)
B3_WORKER="$worker_dir/worker" B3_CODEX="$(command -v codex-acp)" mvn -pl application -am test '-Dtest=SecurityIntegrationTest#b3CodexWorkers' -Dsurefire.failIfNoSpecifiedTests=false
```
