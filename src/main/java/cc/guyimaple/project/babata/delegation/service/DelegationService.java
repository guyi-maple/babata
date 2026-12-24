package cc.guyimaple.project.babata.delegation.service;

import cc.guyimaple.project.babata.delegation.web.response.Choice;
import cc.guyimaple.project.babata.delegation.domain.dto.ConfigurationTurn;
import cc.guyimaple.project.babata.delegation.web.request.Decision;
import cc.guyimaple.project.babata.delegation.domain.dto.Delegation;
import cc.guyimaple.project.babata.delegation.web.request.DiscoveryRequest;
import cc.guyimaple.project.babata.delegation.domain.dto.Management;
import cc.guyimaple.project.babata.delegation.domain.dto.ManagementReply;
import cc.guyimaple.project.babata.delegation.web.response.TaskCard;
import java.util.List;

/** 提供会话委派与任务卡操作，使用当前登录用户的账户上下文。 */
public interface DelegationService {
    /** 返回可用内置助手和按设备区分的本地候选。 */
    List<Choice> choices();

    /** 校验候选、来源与触发策略，幂等保存提案。 */
    TaskCard preview(Delegation command);

    /** 对指定修订登记确认或拒绝，重放时返回原回执。 */
    TaskCard decide(long id, Decision decision);

    /** 按认证账户获取提案及已绑定的任务、运行号。 */
    TaskCard card(long id);

    /** 查询当前账户近期任务状态，不向模型公开任务输入输出。 */
    String recent();

    /** 按名称或编号查询历史，或准备基于当前版本的控制提案。 */
    ManagementReply manage(Management command);

    /** 在当前账户检索目标相关的能力描述与可用状态，不授予执行权。 */
    tools.jackson.databind.JsonNode discover(DiscoveryRequest request);

    /** 通过可信会话提交配置建议，不允许模型自行签发许可。 */
    String configure(ConfigurationTurn turn);

    /** 在可信会话内搜索资源或提交已经绑定的调用，不允许签发授权。 */
    tools.jackson.databind.JsonNode resourceTool(tools.jackson.databind.JsonNode request, java.util.function.Predicate<String> allowed);

    /** 仅对当前账户已冻结的待确认调用提交用户决定。 */
    tools.jackson.databind.JsonNode decideResource(long callId, boolean approved);
}
