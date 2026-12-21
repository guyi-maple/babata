package cc.guyimaple.project.application.service;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DispatcherTest {
    @Test
    void lateResultsCannotReplaceANewAttemptOrTerminalState() {
        assertFalse(Dispatcher.acceptsResult(2, 1, "RUNNING"));
        assertFalse(Dispatcher.acceptsResult(2, 2, "CANCELLED"));
        assertFalse(Dispatcher.acceptsResult(2, 2, "SUCCEEDED"));
        assertTrue(Dispatcher.acceptsResult(2, 2, "UNKNOWN"));
    }
}
