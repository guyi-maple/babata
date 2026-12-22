package cc.guyimaple.project.babata.domain;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** 验证运行上下文拒绝跨账户和不匹配的运行引用。 */
class RunContextTest {
    @Test
    void rejectsForeignVersionsAndUnrelatedRuns() {
        var owner = randomUUID();
        var run = randomUUID();
        var context = new RunContext(owner, randomUUID(), run, randomUUID(),
                "policy", "trace", Instant.now().plusSeconds(60), "request");
        context.requireOwner(new AgentVersionRef(owner, randomUUID(), randomUUID()));
        context.requireRun(new RunIdentificationRef(owner, run));
        assertThrows(SecurityException.class, () ->
                context.requireOwner(new AgentVersionRef(randomUUID(), randomUUID(), randomUUID())));
        assertThrows(SecurityException.class, () -> context.requireRun(new RunIdentificationRef(randomUUID(), run)));
        assertThrows(SecurityException.class, () -> context.requireRun(new RunIdentificationRef(owner, randomUUID())));
    }
}
