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

    /** 返回本账户的新会话默认连接器，尚未设置时返回空映射。 */
    java.util.Map<String, String> binding();

    /** 校验已发布内置版本后保存主助手绑定，不变更历史会话。 */
    void bind(long connectorId);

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
}
