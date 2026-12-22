package cc.guyimaple.project.agent;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;

/** 约定创建绑定会话记忆的聊天客户端构建器。 */
public interface ChatClientFactory {

    /** 通过配置键查找模型后绑定会话。 */
    ChatClient.Builder create(String modelKey, String conversationId);

    /** 将指定模型和会话上下文装配到客户端。 */
    ChatClient.Builder create(ChatModel model, String conversationId);

}
