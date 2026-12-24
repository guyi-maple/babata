package cc.guyimaple.project.babata.agent.web.response;

import com.fasterxml.jackson.annotation.JsonFormat;

/** 所有长整型主键均以字符串传递，避免浏览器丢失精度。 */
public record AgentConnectorView(@JsonFormat(shape=JsonFormat.Shape.STRING) Long id, String name, String implementation,
                @JsonFormat(shape=JsonFormat.Shape.STRING) Long agentId,
                @JsonFormat(shape=JsonFormat.Shape.STRING) Long agentVersionId,
                @JsonFormat(shape=JsonFormat.Shape.STRING) Long deviceConnectorId,
                String toolId, boolean automatic, boolean enabled, boolean available, java.util.List<String> acpModels) {}
