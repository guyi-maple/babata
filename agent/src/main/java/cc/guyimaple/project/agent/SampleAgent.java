package cc.guyimaple.project.agent;

import cc.guyimaple.project.agent.chat.ChatModelFactory;
import cc.guyimaple.project.agent.message.*;
import io.spring.streamsource.flow.FlowSourceAdapter;
import org.springframework.ai.agent.AgentRun;
import org.springframework.ai.agent.RunIdentification;
import org.springframework.ai.agent.chatclient.ChatClientAgent;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.content.Media;
import org.springframework.util.MimeType;
import reactor.adapter.JdkFlowAdapter;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

public record SampleAgent(String code, List<String> system, Map<String, String> params, ChatModelFactory factory) implements Agent {

    @Override
    public String getCode() {
        return this.code;
    }

    @Override
    public Flux<ContentBlock> stream(AgentRequest request) {
        ChatClient client = factory.get(request.model(), request.conversationId(), system, params);

        String text = request.messages()
                .stream()
                .filter(block -> block instanceof TextContentBlock)
                .map(block -> ((TextContentBlock) block).text())
                .collect(Collectors.joining("\n"));
        List<Media> medias = request.messages()
                .stream()
                .filter(block -> block instanceof MediaContentBlock)
                .map(block -> new Media(MimeType.valueOf(block.contentType()), ((MediaContentBlock) block).uri()))
                .toList();

        Prompt prompt = new Prompt(UserMessage.builder().text(text).media(medias).build());
        var agent = ChatClientAgent.builder(client)
                .promptInput()
                .build();
        return Flux.defer(() -> {
            AgentRun<String> run = agent.run(prompt, RunIdentification.forSession(request.conversationId()));
            return JdkFlowAdapter.flowPublisherToFlux(FlowSourceAdapter.toPublisher(run.events()))
                    .doOnCancel(run::cancel)
                    .doOnComplete(run::close)
                    .handle((event, sink) -> {
                        ContentBlock block = ContentBlock.toBlock(event);
                        if (block == null) {
                            return;
                        }
                        sink.next(block);
                        if (block instanceof FinishContentBlock) {
                            sink.complete();
                        }
                    });
        });
    }
}
