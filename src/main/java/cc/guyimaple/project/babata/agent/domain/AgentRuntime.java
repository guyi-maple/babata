package cc.guyimaple.project.babata.agent.domain;

import cc.guyimaple.project.babata.common.domain.AgentInput;
import cc.guyimaple.project.babata.common.domain.AgentVersionRef;
import cc.guyimaple.project.babata.common.domain.ResumeInput;
import cc.guyimaple.project.babata.common.domain.RunContext;
import cc.guyimaple.project.babata.common.domain.RunHandle;
import cc.guyimaple.project.babata.common.domain.RunIdentificationRef;

/** 约定智能体版本解析和运行生命周期操作。 */
public interface AgentRuntime {
    /** 把指定发布版本解析为执行句柄。 */
    AgentHandle resolve(AgentVersionRef version);
    /** 在给定执行上下文中启动运行并返回事件句柄。 */
    RunHandle start(AgentHandle agent, AgentInput input, RunContext context);
    /** 核验标识后从支持的检查点恢复执行。 */
    RunHandle resume(AgentHandle agent, RunIdentificationRef identification,
                     ResumeInput input, RunContext context);
    /** 请求停止句柄所指向的运行。 */
    void cancel(RunHandle handle);
}
