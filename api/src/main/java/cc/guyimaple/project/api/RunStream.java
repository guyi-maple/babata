package cc.guyimaple.project.api;

import cc.guyimaple.project.babata.domain.RunEvent;
import org.springframework.http.codec.ServerSentEvent;
import reactor.core.publisher.Flux;

final class RunStream {
    private RunStream() {}

    static Flux<ServerSentEvent<RunEvent>> encode(Flux<RunEvent> events) {
        return events.map(event -> ServerSentEvent.builder(event)
                .id(Long.toString(event.sequence())).event(event.type()).build());
    }
}
