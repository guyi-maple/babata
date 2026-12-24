package cc.guyimaple.project.babata.task.runtime;

import cc.guyimaple.project.babata.model.domain.entity.ModelConnectorEntity;
import cc.guyimaple.project.babata.model.domain.entity.ModelRevisionEntity;
import java.util.HashMap;
import java.util.Map;

/** 统一单步任务和图节点的模型版本校验字段。 */
public final class ModelSnapshot {
    private ModelSnapshot() {}

    /** 生成不含密钥的固定模型参数。 */
    public static Map<String, Object> of(ModelConnectorEntity model, ModelRevisionEntity revision) {
        // 并发限制按实例聚合，同一实例的多个修订共用配额。
        var policy = new HashMap<String, Object>();
        policy.put("modelConnectorId", model.getId().toString());
        policy.put("modelRevisionId", revision.getId().toString());
        policy.put("modelKey", revision.getModelKey());
        policy.put("temperature", revision.getTemperature());
        policy.put("maxTokens", revision.getMaxTokens());
        policy.put("timeoutSeconds", revision.getTimeoutSeconds());
        return policy;
    }
}
