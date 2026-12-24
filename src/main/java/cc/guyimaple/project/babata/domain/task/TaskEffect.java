package cc.guyimaple.project.babata.domain.task;

/** 外部业务键跨运行稳定，审批绑定具体参数。 */
public record TaskEffect(String key, String operation, String target, String payload, String namespace) {}
