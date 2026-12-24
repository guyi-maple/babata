package cc.guyimaple.project.babata.task.web.request;

/** 描述可选的定时策略与单步任务执行前置条件。 */
public record TaskOptions(String cron, String timezone, String misfire, String reentry,
                          String waitType, String correlation, String target, String mode,
                          Long modelConnectorId, String acpModelId) {}
