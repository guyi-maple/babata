package cc.guyimaple.project.agent.registry;

import cc.guyimaple.project.agent.registry.service.AgentRegistry;
import cc.guyimaple.project.agent.registry.service.impl.DefaultAgentRuntime;
import cc.guyimaple.project.babata.domain.AgentHandle;
import cc.guyimaple.project.babata.domain.AgentInput;
import cc.guyimaple.project.babata.domain.AgentKind;
import cc.guyimaple.project.babata.domain.AgentVersionRef;
import cc.guyimaple.project.babata.domain.ResolvedAgentDefinition;
import cc.guyimaple.project.babata.domain.RunContext;
import cc.guyimaple.project.babata.domain.RunEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import reactor.adapter.JdkFlowAdapter;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/** 验证运行超时、账户隔离和终态清理。 */
@Timeout(15)
class AgentRuntimeTest {
    private final UUID owner = UUID.randomUUID();
    private final AgentInput input = new AgentInput(UUID.randomUUID(), "wait");

    private AgentHandle blockedAgent() {
        var model = new ChatModel() {
            /** 拒绝同步调用以确保测试走流式路径。 */
            @Override
            public ChatResponse call(Prompt prompt) {
                throw new AssertionError("Expected streaming");
            }

            /** 模拟持续阻塞的模型以验证取消及截止时间。 */
            @Override
            public Flux<ChatResponse> stream(Prompt prompt) {
                return Flux.never();
            }
        };
        var ref = new AgentVersionRef(owner, UUID.randomUUID(), UUID.randomUUID());
        return new ChatClientAgentFactory(id -> model, refs -> List.of())
                .build(new ResolvedAgentDefinition(ref, AgentKind.CHAT_CLIENT, UUID.randomUUID(), "test", List.of()));
    }

    private RunContext context(UUID account, Instant deadline) {
        return new RunContext(account, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                "test", "trace", deadline, "key");
    }

    @Test
    void deadlineEndsRunOnceAndRemovesIt() {
        try (var runtime = new DefaultAgentRuntime(mock(AgentRegistry.class), () -> owner)) {
            var agent = blockedAgent();
            var ctx = context(owner, Instant.now().plusMillis(500));
            var handle = runtime.start(agent, input, ctx);
            var events = JdkFlowAdapter.flowPublisherToFlux(handle.events()).collectList().block(Duration.ofSeconds(5));
            assertEquals(List.of("run.started", "run.failed"), events.stream().map(RunEvent::type).toList());
            assertEquals("DEADLINE_EXCEEDED", events.getLast().payload());
            assertThrows(NoSuchElementException.class, () -> runtime.cancel(ctx.runId()));
        }
    }

    @Test
    void duplicateStartAndForeignOwnersAreRejectedAndCancelIsIdempotent() {
        try (var runtime = new DefaultAgentRuntime(mock(AgentRegistry.class), () -> owner)) {
            var agent = blockedAgent();
            var ctx = context(owner, Instant.now().plusSeconds(10));
            assertThrows(SecurityException.class, () -> runtime.start(agent, input, context(UUID.randomUUID(), ctx.deadline())));
            var handle = runtime.start(agent, input, ctx);
            assertThrows(AgentConflict.class, () -> runtime.start(agent, input, ctx));
            runtime.cancel(handle);
            runtime.cancel(handle);
            var events = JdkFlowAdapter.flowPublisherToFlux(handle.events()).collectList().block(Duration.ofSeconds(5));
            assertEquals(List.of("run.started", "run.cancelled"), events.stream().map(RunEvent::type).toList());
            assertTrue(events.stream().allMatch(event -> event.runId().equals(ctx.runId())));
        }
    }
}
