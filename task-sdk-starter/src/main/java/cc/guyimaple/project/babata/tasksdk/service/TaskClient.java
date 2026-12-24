package cc.guyimaple.project.babata.tasksdk.service;

import cc.guyimaple.project.babata.tasksdk.*;
import java.util.List;

/** 组合部署由任务模块实现，独立部署使用同契约的受信 HTTP 客户端。 */
public interface TaskClient {
    /** 只返回可用的内置文本执行器。 */
    List<Choice> choices();

    /** 校验候选与来源，幂等保存一次性提案。 */
    TaskCard preview(Delegation command);

    /** 对指定修订登记确认或拒绝，重放时返回原回执。 */
    TaskCard decide(long id, Decision decision);

    /** 按认证账户获取提案及已绑定的任务、运行号。 */
    TaskCard card(long id);

    /** 查询当前账户近期任务状态，不向模型公开任务输入输出。 */
    String recent();
}
