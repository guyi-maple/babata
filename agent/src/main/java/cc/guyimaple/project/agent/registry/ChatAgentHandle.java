package cc.guyimaple.project.agent.registry;

import cc.guyimaple.project.babata.domain.AgentHandle;
import cc.guyimaple.project.babata.domain.AgentInput;
import cc.guyimaple.project.babata.domain.AgentVersionRef;
import org.springframework.ai.agent.AgentRun;
import org.springframework.ai.agent.RunIdentification;
import org.springframework.ai.agent.chatclient.ChatClientAgent;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.ArrayList;

/** 持有固定版本的聊天智能体及系统指令。 */
public final class ChatAgentHandle implements AgentHandle {
    private final AgentVersionRef version;
    private final String instructions;
    private final ChatClientAgent<Prompt, String> agent;

    ChatAgentHandle(AgentVersionRef version, String instructions, ChatClientAgent<Prompt, String> agent) {
        this.version = version;
        this.instructions = instructions;
        this.agent = agent;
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
