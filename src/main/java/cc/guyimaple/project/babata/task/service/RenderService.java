package cc.guyimaple.project.babata.task.service;

import java.nio.file.Path;

/** 管理私有创作队列和按账户隔离的下载。 */
public interface RenderService {
    /** 独立扩展轮询入口。 */
    void tick();

    /** 轮询一个已提交的等待步骤，消费终态清单或提交固定模板。 */
    boolean poll();

    /** 只返回当前账户已完成步骤的主文件或质检报告。 */
    Path download(long stepId, boolean report);
}
