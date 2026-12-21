package cc.guyimaple.project.agent;


import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class DefaultAgentFactory implements AgentFactory {

    private final Map<String, Agent> agents = new HashMap<>();
    public DefaultAgentFactory(List<Agent> agents) {
        agents.forEach(agent -> this.agents.put(agent.getCode(), agent));
    }

    @Override
    public Agent get(String code) {
        return this.agents.get(code);
    }

}
