package cc.guyimaple.project.babata.agent.domain;

import cc.guyimaple.project.babata.common.domain.AgentVersionRef;

/** 标识已装配完成的智能体运行实例。 */
public interface AgentHandle {
    /** 返回实例固定的账户、智能体和发布版本引用。 */
    AgentVersionRef version();
}
