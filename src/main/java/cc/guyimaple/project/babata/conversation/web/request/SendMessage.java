package cc.guyimaple.project.babata.conversation.web.request;

/** 承载单次会话发送的用户文本。 */
public record SendMessage(String text, Long modelConnectorId, String acpModelId) {}
