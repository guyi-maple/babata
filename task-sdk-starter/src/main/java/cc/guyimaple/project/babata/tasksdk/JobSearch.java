package cc.guyimaple.project.babata.tasksdk;

/** 用户确认的求职条件，模拟站和仅导入模式互斥。 */
public record JobSearch(long conversationId, long messageId, String mode, String resume, int dailyLimit,
                        String cron, int salaryK, String exclude) {}
