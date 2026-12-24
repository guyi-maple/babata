---
name: babata-java
description: 在 Babata 项目生成、修改、重构或审查 Java 后端代码时使用。规范中文注释、按业务模块分层的 Java 包结构、配置实体绑定、PostgreSQL 实体映射和 Spring Data JPA 查询。
---

# Babata Java 开发规范

项目采用单体 Maven 工程，Java 包按“根包 → 业务模块 → 技术分层”组织。使用 Spring Boot、Spring Data JPA 和 PostgreSQL。新代码遵守以下规则，即使附近的旧代码采用其他布局。修改既有代码时聚焦本次涉及的类型和方法，避免无关迁移。

## 注释

- 所有注释优先使用中文，保留必要的英文技术名和标识符。
- 每个 Java 类、接口、枚举、记录及嵌套类型都必须写 Javadoc，说明用途和职责。
- 每个 public 方法和所有接口方法都必须单独写 Javadoc，说明用途和大致逻辑。覆盖隐式 public 的接口方法、Repository 派生查询、Controller 端点及实现类的重写方法。接口描述业务步骤或查询条件，实现类说明如何完成。不能仅重复方法名或仅写继承标记。
- 方法体内的关键步骤必须就近写注释，解释业务分支、边界条件、事务与并发处理、批量查询或结果组装的原因。逻辑变更时同步更新注释。

## 分层与包名

业务根包为 `cc.guyimaple.project.babata`。先确定类型所属模块，再按职责放入模块内的 `domain`、`web`、`service` 等包。禁止在业务根包下直接创建技术分层包。模块按需设置子包，无需创建空目录或独立的 Maven 子工程。

现有模块包括 `agent`、`api`、`capability`、`common`、`conversation`、`delegation`、`device`、`model`、`orchestration`、`security` 和 `task`。下表以任务模块为例，包名均相对于业务根包。

| 组件 | 相对包名示例 | 职责 |
| --- | --- | --- |
| 领域模型 | `task.domain` | 定义领域对象、业务规则和领域契约 |
| Entity | `task.domain.entity` | 映射 PostgreSQL 表、主键、列及必要的关联 |
| Repository | `task.domain.repository` | 封装 JPA 持久化和查询 |
| DTO | `task.domain.dto` | 定义业务内部传递的数据结构 |
| 枚举 | `task.domain.enums` | 定义业务状态和枚举值 |
| Controller | `task.web.controller` | 接收和校验 HTTP 请求，调用 Service 接口并返回响应 |
| 请求实体 | `task.web.request` | 定义 HTTP 请求参数和请求体 |
| 响应实体 | `task.web.response` | 定义对外返回的数据结构 |
| Service 接口 | `task.service` | 定义业务操作契约 |
| Service 实现类 | `task.service.impl` | 实现接口，处理业务规则、事务、查询编排和结果转换 |
| 配置类 | `task.config` | 装配组件并指定扫描范围 |
| 运行时组件 | `task.runtime` | 负责执行任务和调度工作 |

- 按 Controller → Service → Repository 调用。Controller 依赖 Service 接口，禁止直接依赖实现类、Repository 或 Entity。仅在实现内部使用的辅助类型可与实现类同包。
- `domain` 禁止依赖 `web`。HTTP 专用请求和响应放在模块的 `web` 下，需要与内部 DTO 分离时在边界处转换。
- 通用 HTTP 返回、分页、事件流和统一异常处理放在 `api.web` 下，共用响应实体放在 `api.web.response`。业务异常放在所属模块的 `exception` 包，如 `agent.exception`。跨模块共享的领域异常放在 `common.exception`。
- 跨模块共享的领域类型放在 `common.domain`，持久化基类放在 `common.domain.entity`。模块内需要进一步细分时，在技术分层之后追加业务子包，如 `capability.domain.entity.resource` 和 `capability.service.impl.resource`。

## 配置加载

- 禁止使用 Spring 的 `@Value` 加载配置，包括字段、构造器参数、方法参数和 `@Bean` 工厂方法参数。应用配置必须通过 `@ConfigurationProperties` 配置实体统一绑定。
- 按配置前缀组织属性，配置实体放在所属模块的 `config` 包，名称以 `Properties` 结尾。例如 `task.config.TaskProperties` 绑定 `babata.tasks`。配置实体不使用 JPA 的 `@Entity`。
- 将配置实体注册为 Spring Bean，通过构造器或 `@Bean` 方法参数注入。多个组件使用同一组配置时复用同一配置实体。禁止在业务代码中通过 `Environment.getProperty`、`System.getProperty` 或 `System.getenv` 直接读取应用配置。
- 配置字段使用明确的类型，集中声明默认值和必要的校验。定时任务的可配置间隔引用已绑定的配置实体，例如 `@Scheduled(fixedDelayString = "#{@taskProperties.pollMs}")`。不得将密钥、令牌等敏感字段输出到日志或生成的 `toString()` 中。

## 实体映射与 Lombok

- 所有 Entity 类必须继承 `cc.guyimaple.project.babata.common.domain.entity.SuperEntity`。
- 所有 Entity 类必须使用 Lombok 的 `@Data` 注解，并确保保留 JPA 所需的 public 或 protected 无参构造器。
- Entity 字段禁止使用数组类型。集合字段只能声明为 `Set`、`List` 或 `Map`。
- Entity 的每个集合字段都必须标注 `@JdbcTypeCode(SqlTypes.JSON)`，明确指定 Hibernate 按 JSON 格式读写。Liquibase 中对应的列必须使用 `json`、`jsonb` 或其他与 JSON 映射兼容的类型。
- 构造器仅将参数直接赋给字段时，必须使用 Lombok 的 `@RequiredArgsConstructor` 替换手写构造器。替换时核对生成的参数列表和顺序，确保赋值行为不变。包含校验、转换或其他逻辑的构造器保留手写实现。

## 查询决策

所有数据库查询必须通过 JPA，禁止拼接 SQL 或使用 JDBC、JdbcTemplate 等直接查询。每个查询结果必须有对应的 JPA Entity。返回实体或包装实体的类型，如 `Optional<AgentDefinitionEntity>`、`List<AgentDefinitionEntity>`、`Page<AgentDefinitionEntity>`。禁止直接返回 DTO、接口投影、标量、Map 或 Object[]。需要其他业务结构时在 Service 中转换。

按以下顺序选择能满足需求的最简单方案。

1. 简单条件优先用 Spring Data JPA 内置实体查询或方法名派生查询。动态组合条件或方法名过长时使用 `JpaSpecificationExecutor` 和 `Specification`。
2. 涉及关联表时优先二次查询。先查主实体，收集并去重关联键，键集合为空时跳过查询，否则用 `findAllById` 或 `findBy…In` 批量加载关联实体，在 Service 中按键组装。禁止循环逐条查库。
3. 当二次查询可能导致性能问题时，说明具体原因，如大量关联键导致多次分批往返。按真实基数选用 Hibernate 支持的 `@OneToMany`、`@ManyToOne`、`@ManyToMany` 或 `@OneToOne`，结合查询控制抓取范围，检查 N+1、重复记录和分页正确性。
4. 仅当前述方案均无法实现需求时，才允许在 Repository 方法上使用 `@Query(value = "...", nativeQuery = true)`。注释说明限制，使用固定 PostgreSQL SQL 和绑定参数，确保结果列完整映射到对应 Entity。

## 交付检查

配置变更时确认所有配置项均通过配置实体绑定，运行 `SourceLayoutTest` 检查是否引入 Spring 的 `@Value`。核对配置前缀、环境变量映射、默认值及覆盖行为，补充并运行相关配置绑定测试。

新增或移动类型时，核对模块归属、分层、源码目录、包声明和导入。同步检查 Spring 组件、实体与仓库扫描范围、自动配置注册文件、测试和文档中的包路径。包结构变更后运行 `SourceLayoutTest` 和 `ArchitectureTest`，验证目录布局和模块依赖方向。

逐个检查 Entity 字段，确认没有数组，集合字段仅使用 `Set`、`List` 或 `Map`。确认每个集合字段都标注了 `@JdbcTypeCode(SqlTypes.JSON)`，并核对 Liquibase 中对应的列类型是否与 JSON 映射兼容。

逐个检查变更类型的包名、调用方向、类型和方法 Javadoc 及关键步骤注释。确认所有 Entity 均继承 `SuperEntity`、使用 `@Data` 并保留 JPA 所需的无参构造器。确认纯赋值构造器已用 `@RequiredArgsConstructor` 替换。沿查询调用链核对实体返回类型、关联加载次数和原生 SQL 的必要性。开发任务中修正本次引入的违规项并运行相关测试。审查任务中列出具体文件、位置和修正建议。
