package cc.guyimaple.project.babata.capability.service;

import cc.guyimaple.project.babata.capability.domain.dto.CapabilityCandidate;
import java.util.List;

/** 查询当前账户用于任务规划的候选，不执行工具或写入连接器。 */
public interface CapabilitySearch {
    /** 返回当前账户的全部助手候选，供固定引用绑定和委派核对。 */
    List<CapabilityCandidate> assistants();

    /** 按用途、名称和绑定检索，优先返回可用候选。 */
    List<CapabilityCandidate> search(String query, int limit);
    /** 按当前目标为对话选择候选，不把目录诊断当作调用授权。 */
    List<CapabilityCandidate> discover(String goal);

    /** 按完整引用核对所属账户及当前版本，不依赖搜索的分页与排序。 */
    CapabilityCandidate resolve(String ref);

    /** 在一次账户目录快照中核对整个计划的候选。 */
    List<CapabilityCandidate> resolveAll(java.util.Set<String> refs);

}
