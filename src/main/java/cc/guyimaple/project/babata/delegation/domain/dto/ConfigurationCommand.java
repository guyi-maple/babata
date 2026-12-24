package cc.guyimaple.project.babata.delegation.domain.dto;

import java.util.Map;

/** 描述配置意图。身份、来源、审批状态和执行引用均由服务端填充。 */
public record ConfigurationCommand(String kind, String name, String operation, long expected,
                                   Map<String,Object> body, Long rollbackTo, String permit) {}
