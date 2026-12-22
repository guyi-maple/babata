package cc.guyimaple.project.babata.conversation.service;

import cc.guyimaple.project.babata.conversation.Conversation;
import cc.guyimaple.project.babata.conversation.ConversationMessage;
import cc.guyimaple.project.babata.conversation.ConversationUsage;
import cc.guyimaple.project.babata.conversation.CreateConversation;
import cc.guyimaple.project.babata.conversation.SendMessage;
import cc.guyimaple.project.babata.domain.RunEvent;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.UUID;

/** 约定账户隔离的会话维护、历史查询和消息执行操作。 */
public interface ConversationService {

    /** 选择可用的发布版本并固定到新会话。 */
    Conversation create(CreateConversation input);

    /** 按当前账户和会话标识读取详情。 */
    Conversation get(UUID id);

    /** 按最近更新时间分页列出会话。 */
    List<Conversation> list(int limit, int offset);

    /** 按顺序查询消息并附带轮次状态。 */
    List<ConversationMessage> messages(UUID id, int limit, int offset);

    /** 统计成功轮次及其模型用量。 */
    ConversationUsage usage(UUID id);

    /** 按幂等键启动本轮对话或重放已有终态。 */
    Flux<RunEvent> send(UUID id, String key, SendMessage message);
}
