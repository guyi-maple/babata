package cc.guyimaple.project.babata.service.agent;

import cc.guyimaple.project.babata.connector.model.ModelConnector;
import org.springframework.ai.agent.checkpoint.CheckpointStore;

/** 由持久执行环境为当前调用提供检查点和受预算约束的模型。 */
public interface AgentExecution {
    /** 按当前执行身份创建检查点存储，普通交互返回空值。 */
    CheckpointStore checkpoint();

    /** 按当前身份选择普通模型或带预算校验的模型。 */
    ModelConnector model(Long revisionId);
}
