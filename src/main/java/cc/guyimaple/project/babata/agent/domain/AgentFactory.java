package cc.guyimaple.project.babata.agent.domain;

import cc.guyimaple.project.babata.agent.domain.enums.AgentKind;

/** 约定将已解析的版本配置构造成运行句柄的方式。 */
public interface AgentFactory {
    /** 判断工厂能否处理指定智能体种类。 */
    boolean supports(AgentKind kind);
    /** 根据已验证的模型和工具配置构建版本句柄。 */
    AgentHandle build(ResolvedAgentDefinition definition);
}
