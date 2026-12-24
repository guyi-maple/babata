package cc.guyimaple.project.application;

import cc.guyimaple.project.babata.task.domain.dto.LocalApprovalReceipt;
import cc.guyimaple.project.babata.task.domain.entity.MockReceiptEntity;
import cc.guyimaple.project.babata.task.domain.entity.TaskWaitEntity;
import cc.guyimaple.project.babata.task.domain.repository.MockReceiptRepository;
import cc.guyimaple.project.babata.task.service.LocalApproval;
import lombok.RequiredArgsConstructor;
import java.util.Optional;
import java.util.Set;

/** 显式注入测试上下文，模拟写入、取消、异步和丢失回执。 */
@RequiredArgsConstructor
class LocalApprovalFixture implements LocalApproval {
    private final MockReceiptRepository receipts;

    /** 只响应测试能力。 */
    public String ref() { return "mock.write@1"; }

    /** 限制测试场景。 */
    public String mode(String value) {
        if (value==null) return "SYNC";
        if (!Set.of("SYNC","ASYNC","TIMEOUT","CANCEL").contains(value)) throw new IllegalArgumentException();
        return value;
    }

    /** 用唯一调用键落库，再返回模拟的交付阶段。 */
    public String submit(TaskWaitEntity wait,String mode) {
        var receipt = new MockReceiptEntity();
        receipt.setInvocationId(wait.getInvocationId());
        receipt.setBusinessKey("mock.write:"+wait.getRunId());
        receipt.setResult("CANCEL".equals(mode) ? "CANCELLED" : "OK");
        receipts.save(receipt);
        return switch (mode) {
            case "SYNC" -> "CONFIRMED";
            case "CANCEL" -> "CANCELLED";
            case "ASYNC" -> "ACCEPTED";
            case "TIMEOUT" -> "RECONCILE";
            default -> throw new IllegalArgumentException();
        };
    }

    /** 从测试专用回执表读取结果，模拟提供方确认是否已完成。 */
    @Override
    public Optional<LocalApprovalReceipt> receipt(TaskWaitEntity wait) {
        return receipts.findByInvocationId(wait.getInvocationId())
                .map(row -> new LocalApprovalReceipt("OK".equals(row.getResult()), row.getResult()));
    }

    /** 测试回执由唯一操作键保证去重。 */
    public boolean replaySafe() { return true; }

}
