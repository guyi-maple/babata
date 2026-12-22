package cc.guyimaple.project.babata.security.service;

/** 约定只读能力调用前的授权校验与额度预留。 */
public interface PolicyEngine {

    /** 核对账户、资源、来源和授权范围后原子扣减可用次数。 */
    void reserveRead(Long grantId, String scope, Long resourceId, String origin, String dataScope);
}
