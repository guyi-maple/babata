package cc.guyimaple.project.babata.conversation.service;

import cc.guyimaple.project.babata.common.domain.RunEvent;
import cc.guyimaple.project.babata.conversation.web.response.Conversation;
import cc.guyimaple.project.babata.conversation.web.response.ConversationMessage;
import cc.guyimaple.project.babata.conversation.web.response.ConversationUsage;
import cc.guyimaple.project.babata.conversation.web.request.CreateConversation;
import cc.guyimaple.project.babata.conversation.web.request.SendMessage;
import reactor.core.publisher.Flux;

import java.util.List;

/** 约定账户隔离的会话维护、历史查询和消息执行操作。 */
public interface ConversationService {

    /** 查询当前账户选择的模型连接器。 */
    java.util.Map<String, String> babata();

    /** 验证并保存账户的运行时模型选择。 */
    void selectModel(long connectorId);

    /** 选择可用的发布版本并固定到新会话。 */
    Conversation create(CreateConversation input);

    /** 按当前账户和会话标识读取详情。 */
    Conversation get(Long id);

    /** 按最近更新时间分页列出会话。 */
    List<Conversation> list(int limit, int offset);

    /** 按顺序查询消息并附带轮次状态。 */
    List<ConversationMessage> messages(Long id, int limit, int offset);

    /** 统计成功轮次及其模型用量。 */
    ConversationUsage usage(Long id);

    /** 按幂等键启动本轮对话或重放已有终态。 */
    Flux<RunEvent> send(Long id, String key, SendMessage message);

    /** 核对原始轮次与调用编号，提交决定后复用原会话恢复。 */
    RunEvent decide(Long id, java.util.UUID run, String call, boolean approved);
}
