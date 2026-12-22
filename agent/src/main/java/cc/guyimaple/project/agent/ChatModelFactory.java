package cc.guyimaple.project.agent;

import org.springframework.ai.chat.model.ChatModel;

public interface ChatModelFactory {

    ChatModel get(String code);

}
