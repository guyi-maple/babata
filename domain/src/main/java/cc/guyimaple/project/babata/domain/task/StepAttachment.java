package cc.guyimaple.project.babata.domain.task;

/** 服务端确认的附件引用，只含下载定位和可核对的文件元数据。 */
public record StepAttachment(String part, String mediaType, Long bytes, String sha256) {}
