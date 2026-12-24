package cc.guyimaple.project.babata.orchestration.domain.dto;

import java.util.List;

/** 使用逻辑节点标识关联前驱，执行器由调度阶段解析。 */
public record PlanNode(String logicalId, String executorRef, List<String> predecessors) {
    /** 固定依赖集合，防止编译后被外部修改。 */
    public PlanNode {
        predecessors = List.copyOf(predecessors);
    }
}
