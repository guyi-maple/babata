package cc.guyimaple.project.agent.registry;

import cc.guyimaple.project.babata.domain.AgentFactory;
import cc.guyimaple.project.babata.domain.AgentKind;
import cc.guyimaple.project.babata.domain.ResolvedAgentDefinition;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.agent.chatclient.ChatClientAgent;
import org.springframework.ai.agent.checkpoint.CheckpointFeature;
import org.springframework.ai.agent.checkpoint.CheckpointStore;
import java.util.function.Supplier;
import org.springframework.ai.chat.client.ChatClient;
import cc.guyimaple.project.babata.model.ModelConnector;
import org.springframework.ai.tool.ToolCallback;

import java.util.List;
import java.util.function.Function;

/** 按已发布的配置装配模型和运行时工具。 */
@RequiredArgsConstructor
public final class ChatClientAgentFactory implements AgentFactory {
    private final Supplier<CheckpointStore> checkpoints;
    private final Function<Long, ModelConnector> models;
    private final Supplier<List<ToolCallback>> tools;

    /** 交互运行沿用无持久检查点的工厂。 */
    public ChatClientAgentFactory(Function<Long, ModelConnector> models, Supplier<List<ToolCallback>> tools) {
        this(() -> null, models, tools);
    }

    /** 仅接受聊天客户端类型的智能体。 */
    @Override
    public boolean supports(AgentKind kind) {
        return kind == AgentKind.CHAT_CLIENT;
    }

    /** 解析模型与工具回调后构建绑定版本的聊天句柄。 */
    @Override
    public ChatAgentHandle build(ResolvedAgentDefinition definition) {
        return build(definition, tools.get());
    }

    /** 仅启用模型文本输入输出，禁止委派流程继承设备和外部工具。 */
    public ChatAgentHandle textOnly(ResolvedAgentDefinition definition) {
        return build(definition, List.of());
    }

    private ChatAgentHandle build(ResolvedAgentDefinition definition, List<ToolCallback> callbacks) {
        if (!supports(definition.kind())) throw new IllegalArgumentException("Unsupported agent kind");
        var client = ChatClient.builder(models.apply(definition.modelRevisionId()));
        if (!callbacks.isEmpty()) client.defaultTools(callbacks.toArray());
        var builder = ChatClientAgent.builder(client.build()).promptInput();
        var store = checkpoints.get();
        if (store != null) builder.enable(new CheckpointFeature(store));
        var agent = builder.build();
        return new ChatAgentHandle(definition.version(), definition.instructions(), agent);
    }
}
