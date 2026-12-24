package cc.guyimaple.project.babata.service.task;

/** 提供持久运行的账户隔离控制接口。 */
public interface TaskRunService {
    /** 仅对指定账户拥有的运行发起取消，不存在或越权时均报告未找到。 */
    void cancel(long ownerId, long runId);
    /** 撤销一项授权时批量停止本账户受影响的运行。 */
    void cancelAll(long owner, java.util.List<Long> ids);

}
