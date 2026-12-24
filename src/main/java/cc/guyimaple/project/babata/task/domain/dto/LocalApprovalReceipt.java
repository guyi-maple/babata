package cc.guyimaple.project.babata.task.domain.dto;

/** 本地审批处理器按调用编号返回的确认状态与审计结果。 */
public record LocalApprovalReceipt(boolean confirmed, String result) {}
