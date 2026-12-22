package cc.guyimaple.project.application.service;

/** Only a live attempt may consume a late worker result. */
final class Dispatcher {
    private Dispatcher() {}

    static boolean acceptsResult(int currentAttempt, int resultAttempt, String state) {
        return currentAttempt == resultAttempt && ("RUNNING".equals(state) || "UNKNOWN".equals(state));
    }
}
