package cc.guyimaple.project.babata.task.service.impl;

import cc.guyimaple.project.babata.security.auth.TaskAuthentication;
import cc.guyimaple.project.babata.model.connector.ModelConnector;
import cc.guyimaple.project.babata.agent.service.AgentExecution;
import cc.guyimaple.project.babata.model.service.ModelConnectorService;
import cc.guyimaple.project.babata.task.service.ExecutionJournal;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.agent.checkpoint.CheckpointStore;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/** 每次构建智能体时读取当前线程的执行身份，避免不同任务共用用量记录或检查点。 */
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

    /** 后台调用绑定任务用量记录，交互调用沿用账户模型。 */
    @Override
    public ModelConnector model(Long revisionId) {
        return SecurityContextHolder.getContext().getAuthentication() instanceof TaskAuthentication task
                ? new UsageChatModel(models.forTask(revisionId), task, journal) : models.byRevision(revisionId);
    }
}
