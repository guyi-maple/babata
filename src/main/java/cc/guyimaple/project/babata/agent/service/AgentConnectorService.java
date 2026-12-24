package cc.guyimaple.project.babata.agent.service;

import cc.guyimaple.project.babata.common.domain.AcpTool;
import cc.guyimaple.project.babata.common.domain.AgentConnector;
import cc.guyimaple.project.babata.agent.web.request.AgentConnectorInput;
import cc.guyimaple.project.babata.agent.web.response.AgentConnectorView;
import java.util.List;

/** 管理账户内的固定目标和执行适配器。 */
public interface AgentConnectorService {
    /** 分页列出实例及可选状态。 */
    List<AgentConnectorView> list(int limit, int offset);
    /** 验证目标归属、能力和实现后保存绑定。 */
    AgentConnectorView create(AgentConnectorInput input);
    /** 修改实例启停状态，不替换已有引用的目标。 */
    AgentConnectorView enable(Long id, boolean enabled);
    /** 获取在线设备当前声明的所有本地工具。 */
    List<AcpTool> tools();
    /** 校验当前主体可调用指定目标。 */
    AgentConnectorView select(Long id);
    /** 按原智能体及版本选择对应的默认实例。 */
    AgentConnectorView publishedConnector(Long agentId, Long versionId);
    /** 绑定在线设备的外部 Agent。 */
    AgentConnector external(Long id);

    /** 使用系统规划指令和获准工具构造主助手。 */
    AgentConnector babata(Long revision, String instructions, org.springframework.ai.tool.ToolCallback taskTool);

    /** 使用运行时模型执行已发布的内部助手，受限任务禁用工具。 */
    AgentConnector internal(Long id, Long revision, boolean restricted, boolean graphStep);

    /** 向当前账户的设备或内置运行转发取消请求。 */
    void cancel(java.util.UUID id);

    /** 仅从本人已启用的原始实例派生，保持实现与设备工具不变。 */
    AgentConnectorView derive(Long sourceId, String name);

    /** 永久关闭本次配置生成的绑定，后续执行必须获得新许可。 */
    void retire(Long id);
}
