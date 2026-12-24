package cc.guyimaple.project.babata.dto.agent;

import cc.guyimaple.project.babata.domain.AgentKind;

/** 承载新建智能体时提交的名称、说明和种类。 */
public record NewAgent(String name, String description, AgentKind kind) {}
