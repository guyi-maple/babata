package cc.guyimaple.project.babata.domain;

import java.util.List;

/** 由设备网关提供的本地 Agent 通道，设备标识沿用配对记录主键。 */
public interface AcpDeviceConnector {
    /** 列出账户下已在线且允许选择的设备工具。 */
    List<AcpTool> tools(long owner);

    /** 按账户、运行编号请求设备取消，未找到时让其他实现处理。 */
    boolean cancel(RunIdentificationRef run);

    /** 固定设备连接代次，创建只能投递到指定工具的运行适配器。 */
    AgentConnector bind(long owner, long deviceId, String toolId);
}
