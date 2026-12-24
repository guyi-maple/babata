package cc.guyimaple.project.babata.task.service;

import cc.guyimaple.project.babata.task.domain.ProposalContent;
import cc.guyimaple.project.babata.task.web.response.TaskProposal;

/** 接收可信会话来源，管理提案和提交回执。 */
public interface TaskProposalService {
    /** 按会话服务已核验的来源创建草稿，重复来源返回原提案。 */
    TaskProposal draft(long conversationId, long messageId, ProposalContent content);

    /** 按预期版本替换未提交的草稿。 */
    TaskProposal revise(long id, long revision, ProposalContent content);

    /** 查询当前账户提案和可选回执。 */
    TaskProposal get(long id);

    /** 在创建任务的事务内登记回执，仅接受相同版本、摘要和任务的重放。 */
    TaskProposal recordSubmission(long id, long revision, String digest, long taskId);
}
