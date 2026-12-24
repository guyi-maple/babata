package cc.guyimaple.project.babata.capability.service;

import cc.guyimaple.project.babata.capability.CapabilityCandidate;
import java.util.List;

/** 查询当前账户用于任务规划的候选，不执行工具或写入连接器。 */
public interface CapabilitySearch {
    /** 按用途、名称和绑定检索，优先返回可用候选。 */
    List<CapabilityCandidate> search(String query, int limit);
}
