package cc.guyimaple.project.babata.domain.task.service;

import cc.guyimaple.project.babata.domain.task.RunStatus;
import cc.guyimaple.project.babata.domain.task.StepStatus;
import java.util.List;

/** 管理当前账户的手动任务与单步运行。 */
public interface ManualTaskService {
    /** 校验已发布的智能体，创建启用的手动任务并返回标识。 */
    long create(long agentId, String objective, long tokenBudget);

    /** 固定本次执行配置，同一任务内仅重放输入完全相同的触发请求。 */
    long start(long taskId, String key, String text);

    /** 校验运行归属后按步骤标识返回可公开的进度。 */
    List<StepStatus> steps(long runId);

    /** 查询当前账户的运行状态，隐藏其他账户记录。 */
    RunStatus status(long runId);
}
