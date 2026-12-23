# Babata Java 规范整改复核

## 2026-12-23 模块调整

当前模块划分与启动方式见 [README](../README.md#后端模块)。下文保留上次复核的统计与验证范围，文件链接已更新。

## 2026-12-22 复核记录

2026-12-22 按仓库 babata-java 规范复查 10 个 Maven 模块。共 146 个 Java 文件，其中生产源码 133 个、测试源码 13 个。以下结果对应本次工作区。

## 整改对照

| 初始扫描结果 | 整改后 |
| --- | --- |
| 6 个生产文件中有 41 处直接 JDBC 读写 | 全部改为 JPA 实体读写，未使用原生查询或字符串拼接 SQL |
| 6 个控制器包名不符合要求，直接依赖业务实现 | 统一移入 api.controller，项目内注入依赖均为服务接口 |
| 业务接口和实现混合 | 9 个服务契约位于 .service，对应实现位于 .service.impl |
| 示例实体和仓库包名顺序错误 | [AgentEntity](../agent/src/main/java/cc/guyimaple/project/agent/domain/entity/AgentEntity.java) 和 [AgentRepository](../agent/src/main/java/cc/guyimaple/project/agent/domain/repository/AgentRepository.java) 已迁至 common.agent.domain 下，[Application](../application/src/main/java/cc/guyimaple/project/application/Application.java) 已更新扫描范围 |
| 106 个类型和 126 个方法缺少 Javadoc | 复查当前 146 个具名类型及 200 个公开或接口方法，中文 Javadoc 缺失 0 处 |
| 测试直接执行 SQL | [SecurityIntegrationTest](../application/src/test/java/cc/guyimaple/project/application/SecurityIntegrationTest.java) 使用仓库，[MigrationTest](../agent/src/test/java/cc/guyimaple/project/agent/migration/MigrationTest.java) 使用升级前后的两套实体映射。数据库连接仅提供给 Liquibase 执行迁移 |

## 查询与事务

| 入口 | 实现及检查重点 |
| --- | --- |
| [OwnerContextImpl](../security/src/main/java/cc/guyimaple/project/babata/security/service/impl/OwnerContextImpl.java) | 按签发方和主体定位账户，首次注册遇到并发冲突时先独立回滚再读取已提交记录 |
| [PolicyEngineImpl](../security/src/main/java/cc/guyimaple/project/babata/security/service/impl/PolicyEngineImpl.java) | 锁住授权行，在同一事务内复核资源、范围、时效和剩余额度 |
| [CapabilityDispatcherImpl](../capability/src/main/java/cc/guyimaple/project/babata/capability/service/impl/CapabilityDispatcherImpl.java) | 按账户分发默认只读工具，事务外执行搜索，按幂等键保存结果，单独校验审批写入权限 |
| [ModelServiceImpl](../model/src/main/java/cc/guyimaple/project/babata/model/service/impl/ModelServiceImpl.java) | 分开按标识和名称查询模型实体，再按账户加载提供方，响应排除密钥引用 |
| [AgentRegistryImpl](../agent/src/main/java/cc/guyimaple/project/agent/registry/service/impl/AgentRegistryImpl.java) | 按本页智能体标识批量加载草稿，持有定义锁完成版本发布及指针切换 |
| [ConversationServiceImpl](../conversation/src/main/java/cc/guyimaple/project/babata/conversation/service/impl/ConversationServiceImpl.java) | 批量匹配消息和轮次，预留与结算使用独立事务，模型推理期间不持锁 |
| [SampleAgentServiceImpl](../agent/src/main/java/cc/guyimaple/project/agent/service/impl/SampleAgentServiceImpl.java) | 从示例仓库加载实体，在服务中组装提示、参数和会话客户端 |

会话用量在服务内累加全部已完成轮次，内存使用随轮次数增长。同一账户的能力调用会等待该账户的锁。本次未进行大规模压力测试。

## 回归验证

- JDK 21 下执行 `mvn clean verify`，22 项通过，1 项跳过，失败及错误均为 0。跳过的 [LiveModelTest](../agent/src/test/java/cc/guyimaple/project/agent/LiveModelTest.java) 需要显式启用真实模型调用。
- [ArchitectureTest](../application/src/test/java/cc/guyimaple/project/application/ArchitectureTest.java) 检查模块依赖、直接 JDBC 引用、包名、控制器字段、服务实现和仓库查询的实体返回类型。
- [SourceLayoutTest](../application/src/test/java/cc/guyimaple/project/application/SourceLayoutTest.java) 使用编译器语法树检查文件路径、具名类型布局和中文 Javadoc。统计不含构造器和编译器生成的方法，注释的业务含义需结合代码复核。
- 前端 3 项 Node 测试、TypeScript 类型检查和 Vite 生产构建均通过。
