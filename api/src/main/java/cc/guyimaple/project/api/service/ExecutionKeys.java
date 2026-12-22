package cc.guyimaple.project.api.service;

import cc.guyimaple.project.agent.registry.AgentTestInput;
import cc.guyimaple.project.babata.domain.RunEvent;
import reactor.core.publisher.Flux;

import java.util.UUID;
import java.util.function.Supplier;

/** 约定进程内短期请求的幂等执行与结果重放。 */
public interface ExecutionKeys {

    /** 按操作和资源区分请求，同键同输入允许复用结果。 */
    <T> T execute(String operation, UUID resource, String value, Object input, Class<T> type, Supplier<T> action);

    /** 为流式请求保存终态并拒绝并发重复执行。 */
    Flux<RunEvent> stream(UUID resource, String value, AgentTestInput input, Supplier<Flux<RunEvent>> action);
}
