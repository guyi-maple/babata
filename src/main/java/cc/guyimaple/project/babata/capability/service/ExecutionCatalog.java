package cc.guyimaple.project.babata.capability.service;

import cc.guyimaple.project.babata.capability.domain.dto.CapabilityCandidate;
import java.util.List;

/** 由任务模块提供设备、智能体和流程候选，隔离目录与持久任务的依赖。 */
public interface ExecutionCatalog {
    /** 合并当前账户的执行来源，返回标记发布状态的完整目录。 */
    List<CapabilityCandidate> complete(long owner, List<CapabilityCandidate> results);
}
