package cc.guyimaple.project.babata.task.service;

import cc.guyimaple.project.babata.task.domain.entity.TaskEntity;
import cc.guyimaple.project.babata.domain.task.ProposalContent;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** 对同一长期任务分别处理合成站定时扫描、手动导入和消息事件。 */
public interface RecruitmentService {
    /** 确认后绑定任务与可选模拟定时器。 */
    long create(ProposalContent proposal);

    /** 由调度器在持有任务锁时执行一次合成站扫描。 */
    void scan(TaskEntity task, Instant due, Instant now);

    /** 接收用户有权使用的岗位，只生成草稿。 */
    void ingest(long task, List<Map<String,String>> jobs);

    /** 按岗位、会话和消息号去重处理单条消息。 */
    void message(long task, String job, String thread, String message, String text);

    /** 按任务和记录版本确认、拒绝或转为人工处理。 */
    void decide(long task, long item, long version, String action);

    /** 列出匹配结果、跳过原因、草稿和合成回执。 */
    List<Map<String,Object>> items(long task);

    /** 立即撤销模拟发送权限，保留只读历史。 */
    void revoke(long task);
}
