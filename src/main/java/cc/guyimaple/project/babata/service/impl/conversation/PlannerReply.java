package cc.guyimaple.project.babata.service.impl.conversation;

/** 将可展示的助手答复与服务器返回的提案编号分开保存。 */
record PlannerReply(String text, Long proposalId) {}
