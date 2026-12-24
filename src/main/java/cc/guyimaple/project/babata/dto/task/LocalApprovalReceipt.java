package cc.guyimaple.project.babata.dto.task;

/** 本地审批处理器按调用编号返回的确认状态与审计结果。 */
public record LocalApprovalReceipt(boolean confirmed, String result) {}
