package cc.guyimaple.project.babata.driver.capability.resource;

/** 仅将会话标识、媒体类型和受限内容交给驱动。 */
record DirectReply(String session, String type, String body) {}
