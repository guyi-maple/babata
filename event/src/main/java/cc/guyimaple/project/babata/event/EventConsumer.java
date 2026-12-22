package cc.guyimaple.project.babata.event;

import cc.guyimaple.project.babata.domain.task.TaskEvent;

/** 提供持久事件的消费契约。 */
public interface EventConsumer {
    /** 返回用于 Inbox 去重的稳定消费者标识。 */
    String consumerId();

    /** 处理已按消费者和事件标识去重的消息。 */
    void accept(TaskEvent event);
}
