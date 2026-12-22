package cc.guyimaple.project.babata.domain;

public interface AgentFactory {
    boolean supports(AgentKind kind);
    AgentHandle build(ResolvedAgentDefinition definition);
}
