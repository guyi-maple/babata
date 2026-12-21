package cc.guyimaple.project.agent.chat;

import org.springframework.ai.chat.client.ChatClient;

public interface ChatProvider {

    String getCode();

    ChatClient get();

}
