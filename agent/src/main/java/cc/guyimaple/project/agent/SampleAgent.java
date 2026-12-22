package cc.guyimaple.project.agent;

import cc.guyimaple.project.agent.message.ContentBlock;
import cc.guyimaple.project.agent.message.FinishContentBlock;
import cc.guyimaple.project.agent.message.MediaContentBlock;
import cc.guyimaple.project.agent.message.TextContentBlock;
import io.spring.streamsource.flow.FlowSourceAdapter;
import org.springframework.ai.agent.AgentRun;
import org.springframework.ai.agent.RunIdentification;
import org.springframework.ai.agent.chatclient.ChatClientAgent;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.content.Media;
import org.springframework.util.CollectionUtils;
import org.springframework.util.MimeType;
import reactor.adapter.JdkFlowAdapter;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** 将系统提示、文本与媒体消息转换为 Spring AI 请求。 */
public record SampleAgent(List<String> system, Map<String, String> params, ChatClient.Builder builder) implements Agent {

    /** 组装提示和媒体输入，逐个转换运行事件为响应内容块。 */
    @Override
    public Flux<ContentBlock> stream(List<ContentBlock> messages, String conversationId) {
        if (!CollectionUtils.isEmpty(system)) {
            builder.defaultSystem(sys -> {
                sys.text(String.join("\n", system));
                if (!CollectionUtils.isEmpty(params)) {
                    params.forEach(sys::param);
                }
            });
        }
        ChatClient client = builder.build();

        String text = messages.stream()
                .filter(block -> block instanceof TextContentBlock)
                .map(block -> ((TextContentBlock) block).text())
                .collect(Collectors.joining("\n"));
        List<Media> medias = messages.stream()
                .filter(block -> block instanceof MediaContentBlock)
                .map(block -> new Media(MimeType.valueOf(block.contentType()), ((MediaContentBlock) block).uri()))
                .toList();

        Prompt prompt = new Prompt(UserMessage.builder().text(text).media(medias).build());
        var agent = ChatClientAgent.builder(client)
                .promptInput()
                .build();
        // 延迟到订阅时启动运行，取消订阅时同时停止模型调用。
        return Flux.defer(() -> {
            AgentRun<String> run = agent.run(prompt, RunIdentification.forSession(conversationId));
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
