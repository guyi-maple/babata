package cc.guyimaple.project.babata.common.domain;

/** 记录设备上报的本地工具标识及用于选择的设备名称。 */
public record AcpTool(long deviceId, String deviceName, String toolId, java.util.List<String> models) {}
