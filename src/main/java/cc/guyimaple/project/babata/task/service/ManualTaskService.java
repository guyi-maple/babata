package cc.guyimaple.project.babata.task.service;

import cc.guyimaple.project.babata.task.web.response.RunStatus;
import cc.guyimaple.project.babata.task.web.response.StepStatus;
import cc.guyimaple.project.babata.task.web.request.TaskOptions;
import cc.guyimaple.project.babata.task.domain.enums.TaskState;
import java.util.List;
import java.util.Map;

/** 管理当前账户的手动任务与单步运行。 */
public interface ManualTaskService {
    /** 校验已发布的智能体，创建任务并返回标识，未指定预算时不限额。 */
    long create(long agentId, String objective, Long tokenBudget, TaskOptions options, boolean connector);

    /** 分页列出符合状态的任务。 */
    List<Map<String, Object>> list(TaskState state, int limit, int offset);

    /** 查询账户内任务的策略和当前修订号。 */
    Map<String, Object> detail(long id);

    /** 对指定版本启用或暂停后续触发。 */
    void change(long id, long version, TaskState target);

    /** 保留失败历史并按安全策略创建后继运行。 */
    long retry(long runId);

    /** 固定本次执行配置，同一任务内仅重放输入完全相同的触发请求。 */
    long start(long taskId, String key, String text);

    /** 校验任务归属并按创建时间倒序列出历史运行。 */
    List<Map<String, Object>> history(long taskId, int limit, int offset);

    /** 校验运行归属后按步骤标识返回可公开的进度。 */
    List<StepStatus> steps(long runId);

    /** 查询当前账户的运行状态，隐藏其他账户记录。 */
    RunStatus status(long runId);
    /** 绑定已发布图的输入和触发器，立即型同时启动首轮。 */
    Long bind(long id, String version, cc.guyimaple.project.babata.task.domain.ProposalContent content);

    /** 修改未来的定时策略，拒绝陈旧版本。 */
    void reschedule(long id, long version, String cron, String timezone);

    /** 按任务、事件名与外部消息标识路由新运行。 */
    long event(long id, String event, String message);

    /** 确认采用新版本，仅影响后续启动。 */
    void rebind(long id, long version, String binding);

    /** 分页读取已下线来源的历史记录。 */
    List<Map<String,Object>> archive(long id, int limit, int offset);

}
