package cc.guyimaple.project.agent;

import cc.guyimaple.project.agent.message.ContentBlock;
import reactor.core.publisher.Flux;

import java.util.List;

/** 可执行的智能体，接收会话消息并按生成顺序输出内容块。 */
public interface Agent {

    /** 按会话标识处理本轮消息并流式返回文本和终态。 */
    Flux<ContentBlock> stream(List<ContentBlock> messages, String conversationId);

}
