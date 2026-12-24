package cc.guyimaple.project.babata.capability.service.resource;

/** 由部署了任务网关的应用提供资源授权状态。 */
public interface ResourcePublication {
    /** 判断实例是否至少有一个仍有额度且绑定未变化的发布项。 */
    boolean published(long resourceId);
}
