package cc.guyimaple.project.babata.api.web;

import cc.guyimaple.project.babata.common.domain.RunEvent;
import cc.guyimaple.project.babata.api.web.response.RunEventResponse;
import org.springframework.http.codec.ServerSentEvent;
import reactor.core.publisher.Flux;

/** 将领域运行事件编码为客户端可消费的事件流。 */
public final class RunStream {
    private RunStream() {}

    /** 按运行序号和事件类型编码服务端推送数据。 */
    public static Flux<ServerSentEvent<RunEventResponse>> encode(Flux<RunEvent> events) {
        return events.map(event -> ServerSentEvent.builder(RunEventResponse.from(event))
                .id(Long.toString(event.sequence())).event(event.type()).build());
    }
}
