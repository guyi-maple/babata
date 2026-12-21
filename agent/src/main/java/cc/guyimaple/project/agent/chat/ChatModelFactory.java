package cc.guyimaple.project.agent.chat;

import org.springframework.ai.chat.client.ChatClient;

import java.util.List;
import java.util.Map;

public interface ChatModelFactory {

    ChatClient get(String code, String conversationId, List<String> system, Map<String, String> params);

}
