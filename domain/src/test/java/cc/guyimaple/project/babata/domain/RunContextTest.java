package cc.guyimaple.project.babata.domain;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** 验证运行上下文拒绝跨账户和不匹配的运行引用。 */
class RunContextTest {
    @Test
    void rejectsForeignVersionsAndUnrelatedRuns() {
        var owner = 1L;
        var run = randomUUID();
        var context = new RunContext(owner, randomUUID(), run, randomUUID(),
                "policy", "trace", Instant.now().plusSeconds(60), "request");
        context.requireOwner(new AgentVersionRef(owner, 2L, 3L));
        context.requireRun(new RunIdentificationRef(owner, run));
        assertThrows(SecurityException.class, () ->
                context.requireOwner(new AgentVersionRef(4L, 2L, 3L)));
        assertThrows(SecurityException.class, () -> context.requireRun(new RunIdentificationRef(4L, run)));
        assertThrows(SecurityException.class, () -> context.requireRun(new RunIdentificationRef(owner, randomUUID())));
    }
}
