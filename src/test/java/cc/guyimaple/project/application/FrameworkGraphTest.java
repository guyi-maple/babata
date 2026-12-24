package cc.guyimaple.project.application;

import org.junit.jupiter.api.Test;
import org.springframework.ai.agent.InteractionRequiredException;
import org.springframework.ai.agent.ResumeState;
import org.springframework.ai.agent.RunIdentification;
import org.springframework.ai.agent.SelectionPolicy;
import org.springframework.ai.agent.checkpoint.CheckpointFeature;
import org.springframework.ai.agent.checkpoint.CheckpointStore;
import org.springframework.ai.agent.graph.GraphAgent;
import org.springframework.ai.agent.graph.builtins.AgentNodes;
import org.springframework.ai.graph.Graph;
import org.springframework.ai.graph.Node;
import tools.jackson.databind.json.JsonMapper;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

/** 独立验证框架的并行汇合、检查点序列化和恢复边界。 */
class FrameworkGraphTest {
    private final AtomicInteger calls = new AtomicInteger();
    private final JsonMapper json = JsonMapper.builder().build();
    private String snapshot;

    private Node<String, String> branch(String name) {
        return Node.builder(name).inputType(String.class).outputType(String.class).action(text -> {
            calls.incrementAndGet();
            return text + name;
        }).build();
    }

    private GraphAgent<String, String> build() {
        var fork = AgentNodes.parallel("fork", List.of(branch("a"), branch("b")), SelectionPolicy.all());
        var wait = AgentNodes.interrupt("approval", String.class, String.class, text -> text);
        var graph = Graph.sequence(fork).transform(items -> String.join(",", items)).then(wait).build();
        var store = new CheckpointStore() {
            /** 模拟持久化后的字节边界，不跨运行共享状态对象。 */
            public void save(RunIdentification id, ResumeState state) {
                snapshot = json.writerFor(ResumeState.class).writeValueAsString(state);
            }

            /** 从上一次已完成节点的快照重建图。 */
            public ResumeState getLatestSnapshot(RunIdentification id) {
                return snapshot == null ? null : json.readValue(snapshot, ResumeState.class);
            }

            /** 正常结束后清理现场。 */
            public void delete(RunIdentification id) { snapshot = null; }
        };
        return GraphAgent.builder(graph).enable(new CheckpointFeature(store)).build();
    }

    @Test
    void resumesAfterJoinWithoutRepeatingBranches() {
        var run = RunIdentification.random();
        var event = assertThrows(InteractionRequiredException.class, () -> build().result("x", run));
        assertEquals("xa,xb", event.getPayload());
        assertNotNull(snapshot);
        assertEquals("approved", build().resumeResult(run, "approved").output());
        assertEquals(2, calls.get());
        assertNull(snapshot);
    }
}
