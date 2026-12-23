package cc.guyimaple.project.babata.orchestration.service;

/** 为后台任务调度器提供图推进入口。 */
public interface GraphService {
    /** 锁定一个待推进的运行并创建当前所有就绪分支。 */
    boolean advance();
}
