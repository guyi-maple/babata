package cc.guyimaple.project.babata.device.service;

import java.util.Map;

/** 通过模拟站点执行招聘任务和原文送审。 */
public interface RecruitmentService {
    /** 读取任务、匹配、消息和命令历史。 */
    Map<String, Object> dashboard();
    /** 校验搜索条件并立即启动首次搜索。 */
    String create(Map<String, String> options);
    /** 手动搜索、暂停、恢复或停止当前任务。 */
    void action(long task, String action);
    /** 用修改后的正文创建独立审批运行。 */
    String submit(long item, String text);
    /** 在主动轮询中最多触发一个定时任务。 */
    void tick();
}
