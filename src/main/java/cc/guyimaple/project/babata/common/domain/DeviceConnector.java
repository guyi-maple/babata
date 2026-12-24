package cc.guyimaple.project.babata.common.domain;

import java.util.List;
import java.util.Map;

/** 设备网关契约，统一查询、命令投递、回执与本地 Agent 绑定，设备标识沿用配对记录主键。 */
public interface DeviceConnector {
    /** 查询当前账户配对实例、启停状态与能力快照。 */
    List<Map<String, Object>> list();

    /** 列出账户下已在线且允许选择的设备工具。 */
    List<AcpTool> tools(long owner);

    /** 按账户、运行编号请求设备取消，未找到时让其他实现处理。 */
    boolean cancel(RunIdentificationRef run);

    /** 固定设备连接代次，创建只能投递到指定工具的运行适配器。 */
    AgentConnector bind(long owner, long deviceId, String toolId);

    /** 验证消息所属会话并提交命令进度或结果。 */
    Map<String, Object> receive(String connection, long id, String type, Map<String, Object> payload);
    /** 复核连接有效性并领取一条消息。 */
    Map<String, Object> poll(String connection, long id);
    /** 清理当前连接的在线标识。 */
    void disconnect(String connection, long id);
}
