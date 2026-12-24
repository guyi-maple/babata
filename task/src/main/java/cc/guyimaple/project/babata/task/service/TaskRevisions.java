package cc.guyimaple.project.babata.task.service;

import cc.guyimaple.project.babata.task.domain.entity.TaskEntity;
import java.util.Map;

/** 编排入口与任务调度共享的修订和停止规则。调用方在同一事务内持有任务锁。 */
public interface TaskRevisions {
    /** 在取得任务锁前先锁定关联时钟，避免与定时轮询互相等待。 */
    void lockTimer(long owner, long id);

    /** 组装本轮确认的文本和约束，保留原始输入。 */
    String text(TaskEntity task);

    /** 冻结当前任务的规格和授权引用，供运行快照使用。 */
    Map<String,Object> snapshot(TaskEntity task);

    /** 新运行持久化后核对累计数量，到达停止条件时关闭触发。 */
    void finishIfDue(TaskEntity task);
}
