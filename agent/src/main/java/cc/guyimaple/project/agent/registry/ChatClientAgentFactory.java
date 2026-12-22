package cc.guyimaple.project.agent.registry;

import cc.guyimaple.project.babata.domain.AgentFactory;
import cc.guyimaple.project.babata.domain.AgentKind;
import cc.guyimaple.project.babata.domain.ResolvedAgentDefinition;
import org.springframework.ai.agent.chatclient.ChatClientAgent;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.tool.ToolCallback;

import java.util.List;
import java.util.UUID;
import java.util.function.Function;

/** 按已发布的配置装配模型和授权工具。 */
public final class ChatClientAgentFactory implements AgentFactory {
    private final Function<UUID, ChatModel> models;
    private final Function<List<String>, List<ToolCallback>> tools;

    public ChatClientAgentFactory(Function<UUID, ChatModel> models, Function<List<String>, List<ToolCallback>> tools) {
        this.models = models;
        this.tools = tools;
    }

    /** 仅接受聊天客户端类型的智能体。 */
    @Override
    public boolean supports(AgentKind kind) {
        return kind == AgentKind.CHAT_CLIENT;
    }

    /** 解析模型与工具回调后构建绑定版本的聊天句柄。 */
    @Override
    public ChatAgentHandle build(ResolvedAgentDefinition definition) {
        if (!supports(definition.kind())) throw new IllegalArgumentException("Unsupported agent kind");
        var client = ChatClient.builder(models.apply(definition.modelProfileId()));
        if (!definition.capabilityRefs().isEmpty()) client.defaultToolCallbacks(tools.apply(definition.capabilityRefs()));
        var agent = ChatClientAgent.builder(client.build()).promptInput().build();
        return new ChatAgentHandle(definition.version(), definition.instructions(), agent);
    }
}
