package cc.guyimaple.project.babata.domain.task;

import java.util.List;
import java.util.Map;

/** 保存可澄清的单步执行意图；执行引用只表示候选，不能作为已授权的凭证。 */
public record ProposalContent(String objective, List<String> acceptance, Map<String, String> constraints,
                              ProposalTrigger trigger, String executorRef, String input,
                              List<String> missing) {
    public ProposalContent {
        if (objective == null || objective.isBlank() || objective.length() > 2000
                || acceptance == null || constraints == null || missing == null) throw new IllegalArgumentException();
        // 固定参与摘要的集合，防止调用方事后修改草稿。
        acceptance = List.copyOf(acceptance);
        constraints = Map.copyOf(constraints);
        missing = List.copyOf(missing);
    }
}
