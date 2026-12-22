package cc.guyimaple.project.babata.domain.task;

import org.junit.jupiter.api.Test;

import static cc.guyimaple.project.babata.domain.task.ExecutionState.*;
import static org.junit.jupiter.api.Assertions.*;

/** 检查任务生命周期、取消竞争和终态保护。 */
class ExecutionStateTest {
    @Test
    void protectsTerminalResults() {
        for (var state : new ExecutionState[]{SUCCEEDED, FAILED, CANCELLED}) {
            assertSame(state, state.requestCancellation());
            for (var next : values()) assertThrows(IllegalStateException.class, () -> state.transitionTo(next));
        }
    }

    @Test
    void waitsForCancellationAcknowledgementOnlyWhenRunning() {
        assertSame(CANCEL_REQUESTED, QUEUED.transitionTo(RUNNING).requestCancellation());
        assertSame(CANCEL_REQUESTED, CANCEL_REQUESTED.requestCancellation());
        assertThrows(IllegalStateException.class, () -> CANCEL_REQUESTED.transitionTo(SUCCEEDED));
        assertSame(CANCELLED, CANCEL_REQUESTED.transitionTo(CANCELLED));
        for (var state : new ExecutionState[]{WAITING_EVENT, WAITING_USER, RETRY_WAIT}) {
            assertSame(QUEUED, state.transitionTo(QUEUED));
            assertSame(CANCELLED, state.requestCancellation());
        }
    }

    @Test
    void pausedTaskCanResumeButArchivedTaskCannot() {
        var active = TaskState.DRAFT.transitionTo(TaskState.ACTIVE);
        assertSame(active, active.transitionTo(TaskState.PAUSED).transitionTo(active));
        var archived = active.transitionTo(TaskState.COMPLETED).transitionTo(TaskState.ARCHIVED);
        assertThrows(IllegalStateException.class, () -> archived.transitionTo(active));
    }
}
