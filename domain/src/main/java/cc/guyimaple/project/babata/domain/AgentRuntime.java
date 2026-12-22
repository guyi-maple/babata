package cc.guyimaple.project.babata.domain;

public interface AgentRuntime {
    AgentHandle resolve(AgentVersionRef version);
    RunHandle start(AgentHandle agent, AgentInput input, RunContext context);
    RunHandle resume(AgentHandle agent, RunIdentificationRef identification,
                     ResumeInput input, RunContext context);
    void cancel(RunHandle handle);
}
