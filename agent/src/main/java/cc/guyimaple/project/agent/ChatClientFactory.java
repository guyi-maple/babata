package cc.guyimaple.project.agent;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;

public interface ChatClientFactory {

    ChatClient.Builder create(String modelKey, String conversationId);

    ChatClient.Builder create(ChatModel model, String conversationId);

}
