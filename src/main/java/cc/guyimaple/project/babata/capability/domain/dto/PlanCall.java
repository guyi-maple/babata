package cc.guyimaple.project.babata.capability.domain.dto;

/** 冻结单次团队委派的授权、版本和逻辑调用标识。 */
public record PlanCall(long grant, long definition, int revision, String key) {}
