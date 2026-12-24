package cc.guyimaple.project.babata.delegation.web.request;

import cc.guyimaple.project.babata.delegation.domain.dto.ConfigurationCommand;

import java.util.Map;

/** 接收用户提交的配置操作，身份和审批信息由服务端确定。 */
public record ConfigurationRequest(String kind, String name, String operation, long expected,
                                   Map<String, Object> body, Long rollbackTo, String permit) {
    /** 将请求字段转换为配置接口和会话流程共用的命令。 */
    public ConfigurationCommand toCommand() {
        return new ConfigurationCommand(kind, name, operation, expected, body, rollbackTo, permit);
    }
}
