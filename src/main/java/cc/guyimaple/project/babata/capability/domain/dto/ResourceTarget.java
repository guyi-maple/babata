package cc.guyimaple.project.babata.capability.domain.dto;

/** 资源候选冻结的实例、能力定义和资源修订，不携带网络信息。 */
public record ResourceTarget(String resourceId, String capabilityId, long revision) {}
