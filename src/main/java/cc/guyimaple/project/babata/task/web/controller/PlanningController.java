package cc.guyimaple.project.babata.task.web.controller;

import cc.guyimaple.project.babata.task.web.response.TaskProposal;
import cc.guyimaple.project.babata.capability.web.response.CapabilityCandidate;
import cc.guyimaple.project.babata.capability.service.CapabilitySearch;
import cc.guyimaple.project.babata.task.service.TaskProposalService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.List;

/** 暴露只读规划入口，来源绑定与提交回执不接受前端写入。 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class PlanningController {
    private final CapabilitySearch search;
    private final TaskProposalService proposals;

    /** 搜索当前账户的能力候选，默认只展示十项。 */
    @GetMapping("/capabilities/search")
    public List<CapabilityCandidate> search(@RequestParam(name = "q", defaultValue = "") String query,
                                             @RequestParam(name = "limit", defaultValue = "10") int limit) {
        return search.search(query, limit);
    }

    /** 读取所属账户的提案及已登记的任务回执。 */
    @GetMapping("/task-proposals/{id}")
    public TaskProposal get(@PathVariable("id") long id) {
        return proposals.get(id);
    }
}
