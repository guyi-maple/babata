package cc.guyimaple.project.babata.task.service;

import java.util.List;
import java.util.Map;

/** 负责工作流与团队定义的版本管理和受控调用。 */
public interface PlanService {
    /** 登记草稿并创建对应的长期任务。 */
    Map<String, Object> create(String kind, String name, Map<String, Object> body);

    /** 根据修订号替换草稿。 */
    Map<String, Object> save(String kind, long id, long version, Map<String, Object> body);

    /** 校验编排和权限后冻结新版本。 */
    Map<String, Object> publish(String kind, long id, long version);

    /** 按所属账户读取草稿或历史版本。 */
    Map<String, Object> get(String kind, long id, Integer revision);

    /** 在账户内分页列出定义。 */
    List<Map<String, Object>> list(String kind, int limit, int offset);

    /** 按触发键幂等启动工作流或委派团队。 */
    long invoke(String kind, long id, String key, Map<String, Object> input);

    /** 返回原计划中的父子关系及实际调用进度。 */
    List<Map<String, Object>> tree(long run);
    /** 预检委派图，限定为已授权文本候选和单一输入。 */
    void validateText(Map<String,Object> body);

    /** 从已锁定任务的不可变版本启动，后台调度不依赖请求线程身份。 */
    long launchBound(cc.guyimaple.project.babata.task.domain.entity.TaskEntity task, String key,
                     java.time.Instant now, boolean overlap);

    /** 读取任务所属流程的最新发布版本并重新验证文本授权边界。 */
    Map<String,Object> latest(long task);

    /** 只校验自动生成的流程和参数，返回确认时须保持一致的绑定摘要。 */
    String preview(Map<String,Object> body,Map<String,Object> input);

    /** 在画布预览时复用发布和运行的校验，不投递步骤。 */
    void validateGraph(Map<String,Object> body,Map<String,Object> input);

}
