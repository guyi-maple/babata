package cc.guyimaple.project.babata.connector.model;

import org.springframework.ai.chat.model.ChatModel;

/** 已绑定模型修订的统一调用接口，沿用 ChatModel 的同步、流式和订阅取消语义。 */
public interface ModelConnector extends ChatModel {
}
