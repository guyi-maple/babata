package cc.guyimaple.project.babata.agent.runtime;

import cc.guyimaple.project.babata.agent.domain.AgentHandle;
import cc.guyimaple.project.babata.common.domain.AgentInput;
import cc.guyimaple.project.babata.common.domain.AgentVersionRef;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.agent.AgentRun;
import org.springframework.ai.agent.RunIdentification;
import org.springframework.ai.agent.Agent;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.ArrayList;

/** 持有固定版本的聊天智能体及系统指令。 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public final class ChatAgentHandle implements AgentHandle {
    private final AgentVersionRef version;
    private final String instructions;
    private final Agent<Prompt, String> agent;
    private final InteractiveCheckpoint checkpoint;

    /** 使用服务端恢复的工具回执继续模型推理，不再次执行原调用。 */
    public AgentRun<String> resume(RunIdentification id, String state) {
        if (checkpoint == null) throw new IllegalStateException("Missing interactive checkpoint");
        checkpoint.restore(state);
        return agent.resumeRun(id, Boolean.TRUE, true);
    }

    /** 返回构建该句柄时选定的账户与版本引用。 */
    @Override
    public AgentVersionRef version() {
        return version;
    }

    /** 按时间顺序拼接系统提示、历史问答和本轮输入并启动运行。 */
    public AgentRun<String> start(AgentInput input, RunIdentification run, boolean streaming) {
        var messages = new ArrayList<Message>();
        messages.add(new SystemMessage(instructions));
        for (var turn : input.history()) {
            messages.add(new UserMessage(turn.user()));
            messages.add(new AssistantMessage(turn.assistant()));
        }
        messages.add(new UserMessage(input.text()));
        var prompt = new Prompt(messages);
        return agent.run(prompt, run, streaming);
    }
}
