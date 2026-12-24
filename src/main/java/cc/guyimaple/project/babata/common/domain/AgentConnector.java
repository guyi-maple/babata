package cc.guyimaple.project.babata.common.domain;

/** 已绑定单个实例目标的运行接口，通过运行句柄订阅增量和终态。 */
public interface AgentConnector {
    /** 校验当前主体并将输入发送到固定目标。 */
    RunHandle start(AgentInput input, RunContext context);

    /** 仅向启动运行的原目标请求取消。 */
    void cancel(RunHandle handle);

    /** 未实现检查点的适配器必须明确拒绝恢复。 */
    default RunHandle resume(RunIdentificationRef run, ResumeInput input, RunContext context) {
        throw new UnsupportedOperationException("Resume unavailable");
    }
}
