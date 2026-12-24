package cc.guyimaple.project.babata.capability.service.resource;

import cc.guyimaple.project.babata.capability.web.response.CapabilityCandidate;
import java.util.List;

/** 生成供任务网关检查和发布的资源目录。 */
public interface ResourceCatalog {
    /** 按账户批量解析有效入口、操作和契约，生成不含凭据的候选。 */
    List<CapabilityCandidate> candidates();

    /** 检查资源是否属于当前账户，跨账户统一返回不存在。 */
    void requireOwned(long id);
}
