package cc.guyimaple.project.babata.domain.task.service;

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
}
