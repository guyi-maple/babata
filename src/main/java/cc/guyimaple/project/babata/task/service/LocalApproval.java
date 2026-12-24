package cc.guyimaple.project.babata.task.service;

import cc.guyimaple.project.babata.task.domain.dto.LocalApprovalReceipt;
import cc.guyimaple.project.babata.task.domain.entity.TaskWaitEntity;
import java.util.Optional;

/** 可选的事务内审批处理器。没有明确注册时禁止发起本地写入。 */
public interface LocalApproval {
    /** 指定处理器支持的唯一版本引用。 */
    String ref();

    /** 校验并规范化执行参数。 */
    String mode(String value);

    /** 在审批事务内登记回执并返回下一等待阶段。 */
    String submit(TaskWaitEntity wait, String mode);

    /** 按原调用编号只读查询，缺少回执时返回空值，禁止重新派发。 */
    Optional<LocalApprovalReceipt> receipt(TaskWaitEntity wait);

    /** 默认禁止在失租后重放可能产生外部写入的步骤。 */
    default boolean replaySafe() { return false; }

}
