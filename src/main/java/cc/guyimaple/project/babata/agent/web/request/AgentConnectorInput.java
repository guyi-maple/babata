package cc.guyimaple.project.babata.agent.web.request;

/** 新建时只能选择一个发布版本或一对设备、工具。 */
public record AgentConnectorInput(String name, String implementation, Long agentVersionId, Long deviceConnectorId, String toolId) {}
