package cc.guyimaple.project.babata.task.web.response;

import cc.guyimaple.project.babata.task.domain.ProposalContent;

import java.time.Instant;

/** 以十进制字符串传输来源和提案编号；任务编号及提交时间同时存在时才有提交回执。 */
public record TaskProposal(String id, String conversationId, String messageId, long revision,
                           ProposalContent content, String digest, String taskId, Instant submittedAt) {}
