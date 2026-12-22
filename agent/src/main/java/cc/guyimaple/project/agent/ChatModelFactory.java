package cc.guyimaple.project.agent;

import org.springframework.ai.chat.model.ChatModel;

/** 提供按模型代码解析聊天模型的入口。 */
public interface ChatModelFactory {

    /** 在当前账户范围内查找指定代码对应的模型。 */
    ChatModel get(String code);

}
