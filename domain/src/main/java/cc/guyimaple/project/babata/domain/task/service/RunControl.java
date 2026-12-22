package cc.guyimaple.project.babata.domain.task.service;

import cc.guyimaple.project.babata.domain.task.RunUpdate;
import java.util.List;
import java.util.Map;
import java.util.function.LongFunction;

/** 提供当前账户的信号、审批及脱敏回放操作。 */
public interface RunControl {
    /** 发布可提前到达的单次用户信号。 */
    void signal(String correlation);

    /** 分页查询当前账户指定阶段的审批。 */
    List<Map<String, Object>> approvals(String status, int limit, int offset);

    /** 绑定原摘要和版本后做出单次审批决定。 */
    void decide(long id, long version, String hash, boolean approved);

    /** 按账户校验运行后返回审批和实际调用轨迹。 */
    Map<String, Object> audit(long run);

    /** 在请求线程验证身份，为后续异步回放固定账户和运行。 */
    LongFunction<List<RunUpdate>> stream(long run);
}
