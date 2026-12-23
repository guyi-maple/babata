package cc.guyimaple.project.babata.domain.task.service;

import java.util.Map;

/** 对接受信任账户的 FlowGram 持久运行时。 */
public interface FlowGramService {
    /** 返回当前账户可用的执行器及版本。 */
    Map<String, Object> info();

    /** 使用当前草稿或者指定版本校验图和实际输入。 */
    Map<String, Object> validate(long id, Integer revision, Map<String, Object> inputs);

    /** 仅从账户内不可变的画布版本提交任务。 */
    Map<String, Object> run(long id, int revision, String key, Map<String, Object> inputs);

    /** 读取节点执行进度、消息和变量快照。 */
    Map<String, Object> report(String taskId);

    /** 获取结束节点产生的结构化输出。 */
    Map<String, Object> result(String taskId);

    /** 请求运行时取消指定任务。 */
    Map<String, Object> cancel(String taskId);

    /** 领取一条已审批的任务或取消命令，事务外对账并持久化回执。 */
    boolean poll();
}
