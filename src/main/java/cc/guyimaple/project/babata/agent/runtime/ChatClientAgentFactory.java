package cc.guyimaple.project.babata.agent.runtime;

import cc.guyimaple.project.babata.model.connector.ModelConnector;
import cc.guyimaple.project.babata.agent.domain.AgentFactory;
import cc.guyimaple.project.babata.agent.domain.enums.AgentKind;
import cc.guyimaple.project.babata.agent.domain.ResolvedAgentDefinition;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.agent.chatclient.ChatClientAgent;
import org.springframework.ai.agent.ExecutionContextPropagation;
import org.springframework.ai.agent.graph.ModelGraphAgent;
import org.springframework.ai.agent.graph.builtins.AgentNodes;
import org.springframework.ai.graph.Graph;
import org.springframework.ai.agent.checkpoint.CheckpointFeature;
import org.springframework.ai.agent.checkpoint.CheckpointStore;
import java.util.function.Supplier;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.tool.ToolCallback;

import java.util.List;
import java.util.function.Function;

/** 按已发布的配置装配模型和运行时工具。 */
@RequiredArgsConstructor
public final class ChatClientAgentFactory implements AgentFactory {
    private final Supplier<CheckpointStore> checkpoints;
    private final Function<Long, ModelConnector> models;
    private final Function<ResolvedAgentDefinition, List<ToolCallback>> tools;

    /** 仅接受聊天客户端类型的智能体。 */
    @Override
    public boolean supports(AgentKind kind) {
        return kind == AgentKind.CHAT_CLIENT;
    }

    /** 解析模型与工具回调后构建绑定版本的聊天句柄。 */
    @Override
    public ChatAgentHandle build(ResolvedAgentDefinition definition) {
        return build(definition, tools.apply(definition));
    }

    /** 主助手在当前轮次追加任务工具，普通助手无法取得任务管理入口。 */
    public ChatAgentHandle babata(ResolvedAgentDefinition definition, ToolCallback taskTool) {
        if (definition.version().agentId() != 0L) throw new IllegalArgumentException();
        var callbacks = new java.util.ArrayList<>(tools.apply(definition));
        callbacks.add(taskTool);
        return build(definition, callbacks);
    }

    /** 仅启用模型文本输入输出，禁止委派流程继承设备和外部工具。 */
    public ChatAgentHandle textOnly(ResolvedAgentDefinition definition) {
        return build(definition, List.of());
    }

    private ChatAgentHandle build(ResolvedAgentDefinition definition, List<ToolCallback> callbacks) {
        return build(definition, callbacks, false);
    }

    /** 已持久化的图步骤独立装配模型与工具，仅由外层图保存检查点。 */
    public ChatAgentHandle graphStep(ResolvedAgentDefinition definition, boolean restricted) {
        return build(definition, restricted ? List.of() : tools.apply(definition), true);
    }

    private ChatAgentHandle build(ResolvedAgentDefinition definition, List<ToolCallback> callbacks, boolean graphStep) {
        if (!supports(definition.kind())) throw new IllegalArgumentException("Unsupported agent kind");
        var model = models.apply(definition.modelRevisionId());
        var client = ChatClient.builder(model);
        if (!callbacks.isEmpty()) client.defaultTools(callbacks.toArray());
        var builder = ChatClientAgent.builder(client.build()).promptInput();
        var store = checkpoints.get();
        if (graphStep) {
            var child = AgentNodes.subAgent("assistant", builder.build(), ExecutionContextPropagation.ISOLATED);
            var graph = ModelGraphAgent.builder(Graph.sequence(child).build(), model);
            if (store != null) graph.enable(new CheckpointFeature(store));
            return new ChatAgentHandle(definition.version(), definition.instructions(), graph.build(), null);
        }
        var interactive = store == null && callbacks.stream()
                .anyMatch(tool -> InteractiveCheckpoint.requiresDecision(tool.getToolDefinition().name())) ? new InteractiveCheckpoint() : null;
        if (interactive != null) builder.interceptor(interactive).enable(new CheckpointFeature(interactive));
        if (store != null) builder.enable(new CheckpointFeature(store));
        return new ChatAgentHandle(definition.version(), definition.instructions(), builder.build(), interactive);
    }
}
