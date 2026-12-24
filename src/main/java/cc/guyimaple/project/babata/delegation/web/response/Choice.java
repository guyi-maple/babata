package cc.guyimaple.project.babata.delegation.web.response;

/** 主助手可见的候选及设备绑定，工具声明不等于写权限。 */
public record Choice(String ref, String name, String purpose, String deviceId, String deviceName, String toolId, String deviceVersion) {}
