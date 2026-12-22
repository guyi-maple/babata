package cc.guyimaple.project.agent.registry;

import cc.guyimaple.project.babata.domain.AgentKind;

public record NewAgent(String name, String description, AgentKind kind) {}
