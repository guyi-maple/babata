package cc.guyimaple.project.application.service;

/** 判断迟到的工作结果是否仍属于可接收结果的执行尝试。 */
final class Dispatcher {
    private Dispatcher() {}

    static boolean acceptsResult(int currentAttempt, int resultAttempt, String state) {
        return currentAttempt == resultAttempt && ("RUNNING".equals(state) || "UNKNOWN".equals(state));
    }
}
