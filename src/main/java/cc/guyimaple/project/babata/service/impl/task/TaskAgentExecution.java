package cc.guyimaple.project.babata.service.impl.task;

import cc.guyimaple.project.babata.auth.security.TaskAuthentication;
import cc.guyimaple.project.babata.connector.model.ModelConnector;
import cc.guyimaple.project.babata.service.agent.AgentExecution;
import cc.guyimaple.project.babata.service.model.ModelConnectorService;
import cc.guyimaple.project.babata.service.task.ExecutionJournal;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.agent.checkpoint.CheckpointStore;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/** 每次构建智能体时读取当前线程的执行身份，避免不同任务共用预算或检查点。 */
@Component
@RequiredArgsConstructor
final class TaskAgentExecution implements AgentExecution {
    private final ModelConnectorService models;
    private final ExecutionJournal journal;

    /** 只为已绑定执行尝试的任务恢复持久检查点。 */
    @Override
    public CheckpointStore checkpoint() {
        return SecurityContextHolder.getContext().getAuthentication() instanceof TaskAuthentication task
                ? new TaskCheckpointStore(task, journal) : null;
    }

    /** 后台调用绑定任务预算，交互调用沿用账户模型。 */
    @Override
    public ModelConnector model(Long revisionId) {
        return SecurityContextHolder.getContext().getAuthentication() instanceof TaskAuthentication task
                ? new BudgetedChatModel(models.forTask(revisionId), task, journal) : models.byRevision(revisionId);
    }
}
