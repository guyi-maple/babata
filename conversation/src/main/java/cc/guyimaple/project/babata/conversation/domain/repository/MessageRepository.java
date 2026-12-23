package cc.guyimaple.project.babata.conversation.domain.repository;

import cc.guyimaple.project.babata.conversation.domain.entity.MessageEntity;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/** 负责会话中按序排列的用户或助手消息的持久化和实体查询。 */
public interface MessageRepository extends JpaRepository<MessageEntity, Long> {

    /** 按账户、会话和运行标识集合批量加载问答消息。 */
    List<MessageEntity> findByOwnerIdAndConversationIdAndRunIdIn(Long ownerId, Long conversationId, Set<UUID> runIds);

    /** 在指定账户的会话中按消息序号升序分页读取。 */
    List<MessageEntity> findByOwnerIdAndConversationIdOrderBySequence(Long ownerId, Long conversationId, Pageable page);
}
