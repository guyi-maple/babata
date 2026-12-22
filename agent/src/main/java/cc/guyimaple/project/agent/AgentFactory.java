package cc.guyimaple.project.agent;

import org.springframework.core.Ordered;

/** 约定按类型选择智能体工厂及构造会话实例的方式。 */
public interface AgentFactory extends Ordered {

    /** 返回默认优先级零，供 Spring 排序。 */
    @Override
    default int getOrder() {
        return 0;
    }

    /** 声明工厂支持的智能体类型代码。 */
    String forType();

    /** 按智能体代码、会话和模型标识创建可执行实例。 */
    Agent create(String code, String conversationId, String modelKey);

}
