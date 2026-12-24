package cc.guyimaple.project.babata.task.runtime;

import cc.guyimaple.project.babata.common.domain.AgentConnector;
import cc.guyimaple.project.babata.common.domain.AgentInput;
import cc.guyimaple.project.babata.common.domain.RunContext;

/** 跨越准备事务传递运行句柄和不可变输入，不携带持久化实体。 */
record PreparedStep(AgentConnector agent, AgentInput input, RunContext context) {}
