package cc.guyimaple.project.babata.task.service;

import java.time.Instant;

/** 为后台轮询提供独立的短事务边界。 */
public interface TaskMaintenance {
    /** 按传入的时钟领取并推进一条定时策略。 */
    void fire(Instant now);
}
