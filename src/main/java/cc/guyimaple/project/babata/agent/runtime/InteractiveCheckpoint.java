package cc.guyimaple.project.babata.agent.runtime;

import org.springframework.ai.agent.ExecutionContext;
import org.springframework.ai.agent.InteractionRequiredException;
import org.springframework.ai.agent.ResumeState;
import org.springframework.ai.agent.RunIdentification;
import org.springframework.ai.agent.checkpoint.CheckpointStore;
import org.springframework.ai.agent.tools.ToolCallInterceptor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import tools.jackson.databind.json.JsonMapper;
import java.util.ArrayList;
import java.util.List;

/** 单个交互句柄的检查点，只有遇到待审批回执时才交给会话事务持久化。 */
final class InteractiveCheckpoint implements CheckpointStore, ToolCallInterceptor {
    private static final JsonMapper JSON = JsonMapper.builder().addModule(new org.springframework.ai.agent.serialization.MessageModule()).build();
    private ResumeState snapshot;

    static boolean requiresDecision(String name) {
        return "capability_invoke".equals(name) || name.startsWith("approve_device_");
    }

    /** 回调先登记精确调用，等待用户时中断模型循环，绝不在这里批准。 */
    @Override
    public String aroundToolCall(Joinpoint next, String name, String arguments, ExecutionContext context) {
        var result = next.proceed(name, arguments, context);
        if (!requiresDecision(name) || !context.getRunId().sessionId().matches("[0-9]+/[0-9]+"))
            return result;
        var receipt = JSON.readTree(result);
        if (!"WAITING_USER".equals(receipt.path("status").asString(""))) return result;
        var root = context.getRoot();
        var mapper = root.getJsonMapper();
        var history = new ArrayList<>(root.getConversation().toSerializedForm(mapper));
        // 原始参数只来自服务端已登记的调用，恢复时补入同一调用的最终回执。
        var id = receipt.get("callId").asString();
        history.add(mapper.valueToTree(AssistantMessage.builder().content("").toolCalls(List.of(
                new AssistantMessage.ToolCall(id, "function", name, arguments))).build()));
        var state = ResumeState.forLeaf(name, history, root.getStorage().toSerializedForm(), root.getUsage());
        var pending = JSON.createObjectNode().put("snapshot", JSON.writerFor(ResumeState.class).writeValueAsString(state));
        pending.set("receipt", receipt);
        throw new InteractionRequiredException(pending.toString(), root.getRunId(), root.getPath());
    }

    void restore(String payload) {
        var data = JSON.readTree(payload);
        var state = JSON.readValue(data.get("snapshot").asString(), ResumeState.class);
        var messages = new ArrayList<>(state.getSerializedConversation());
        var receipt = data.get("receipt");
        var id = receipt.get("id").asString();
        messages.add(JSON.valueToTree(ToolResponseMessage.builder().responses(List.of(
                new ToolResponseMessage.ToolResponse(id, state.getName(), receipt.toString()))).build()));
        snapshot = ResumeState.forLeaf(state.getName(), messages, state.getSerializedStorage(), state.getUsage());
    }

    /** 仅保留当前轮次的框架现场。 */
    public void save(RunIdentification id, ResumeState state) { snapshot = state; }

    /** 重建句柄后由恢复入口装入原始现场。 */
    public ResumeState getLatestSnapshot(RunIdentification id) { return snapshot; }

    /** 正常结束后释放本轮记忆。 */
    public void delete(RunIdentification id) { snapshot = null; }
}
