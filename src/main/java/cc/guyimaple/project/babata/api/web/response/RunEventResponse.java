package cc.guyimaple.project.babata.api.web.response;

import cc.guyimaple.project.babata.common.domain.RunEvent;
import cc.guyimaple.project.babata.common.domain.TokenUsage;

import java.util.UUID;

/** 消息终态和服务器推送共用的运行事件响应。 */
public record RunEventResponse(UUID runId, long sequence, String type, String payload, TokenUsage usage) {
    /** 取出领域事件中对客户端公开的标识、序号、负载及用量。 */
    public static RunEventResponse from(RunEvent event) {
        return new RunEventResponse(event.runId(), event.sequence(), event.type(), event.payload(), event.usage());
    }
}
