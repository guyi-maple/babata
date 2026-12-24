package cc.guyimaple.project.babata.delegation.web.response;

/** 返回提案和首轮运行的稳定引用，提案没有通过时不产生任务标识。 */
public record TaskCard(String id, long revision, String digest, String objective, String input,
                       String executorRef, String executorName, String state, String taskId, String runId, String schedule,
                       String conflict, String scope) {}
