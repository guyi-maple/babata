package cc.guyimaple.project.babata.common.domain;

import java.util.concurrent.Flow;

/** 提供活跃运行的标识和事件订阅入口。 */
public interface RunHandle {
    /** 取得可在账户范围内定位运行的复合标识。 */
    RunIdentificationRef identification();
    /** 发布按执行顺序产生的运行事件。 */
    Flow.Publisher<RunEvent> events();
}
