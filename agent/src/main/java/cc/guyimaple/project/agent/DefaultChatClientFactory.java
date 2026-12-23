package cc.guyimaple.project.agent;

import lombok.RequiredArgsConstructor;
import org.springframework.ai.chat.client.ChatClient;
import cc.guyimaple.project.babata.model.ModelConnector;
import org.springframework.ai.session.SessionService;
import org.springframework.ai.session.advisor.SessionAdvisors;
import org.springframework.ai.session.compaction.TurnCountTrigger;
import org.springframework.ai.session.compaction.WindowCompactionStrategy;
import org.springframework.ai.tool.ToolCallback;

import java.util.List;
import java.util.Optional;

/** 为聊天客户端绑定模型、会话及历史压缩策略。 */
@RequiredArgsConstructor
public class DefaultChatClientFactory implements ChatClientFactory {

    private final ChatModelFactory factory;
    private final SessionService sessions;
    private final List<ToolCallback> tools;

    /** 兼容单独使用示例模块且未装配工具的调用方。 */
    public DefaultChatClientFactory(ChatModelFactory factory, SessionService sessions) {
        this(factory, sessions, List.of());
    }

    /** 解析模型键，找不到模型时拒绝创建客户端。 */
    @Override
    public ChatClient.Builder create(String modelKey, String conversationId) {
        ModelConnector model = Optional.ofNullable(this.factory.get(modelKey))
                .orElseThrow(() -> new RuntimeException("chat model not found"));
        return this.create(model, conversationId);
    }

    /** 注册会话顾问并将压缩窗口限制在最近十轮。 */
    @Override
    public ChatClient.Builder create(ModelConnector model, String conversationId) {
        var client = ChatClient.builder(model);
        if (!tools.isEmpty()) client.defaultTools(tools.toArray());
        return client
                .defaultAdvisors(SessionAdvisors.builder(sessions)
                        .compaction(new TurnCountTrigger(10), WindowCompactionStrategy.builder().lastTurns(10).build())
                        .build())
                .defaultAdvisors(SessionAdvisors.session(conversationId));
    }
}
