package cc.guyimaple.project.babata.runtime.task;

import cc.guyimaple.project.babata.domain.AgentConnector;
import cc.guyimaple.project.babata.domain.AgentInput;
import cc.guyimaple.project.babata.domain.RunContext;

/** 跨越准备事务传递运行句柄和不可变输入，不携带持久化实体。 */
record PreparedStep(AgentConnector agent, AgentInput input, RunContext context) {}
