package cc.guyimaple.project.babata.capability.resource.driver;

/** 仅将会话标识、媒体类型和受限内容交给驱动。 */
record DirectReply(String session, String type, String body) {}
