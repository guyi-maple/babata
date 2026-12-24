package cc.guyimaple.project.babata.planner.orchestration;

import cc.guyimaple.project.babata.dto.orchestration.PlanNode;
import java.util.List;

/** 将已发布的编排版本转换为可调度步骤。 */
public interface OrchestrationProvider {
    /** 声明支持的策略名称。 */
    String strategy();

    /** 校验账户内的版本引用和依赖关系，按拓扑顺序返回计划。 */
    List<PlanNode> compile(long ownerId, String versionRef);
}
