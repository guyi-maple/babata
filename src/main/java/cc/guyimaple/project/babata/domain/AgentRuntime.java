package cc.guyimaple.project.babata.domain;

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
