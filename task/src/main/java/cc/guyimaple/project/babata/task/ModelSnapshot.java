package cc.guyimaple.project.babata.task;

import cc.guyimaple.project.babata.common.domain.entity.ModelProfileEntity;
import cc.guyimaple.project.babata.common.domain.entity.ModelProviderEntity;
import java.util.HashMap;
import java.util.Map;

/** 统一单步任务和图节点的模型版本校验字段。 */
public final class ModelSnapshot {
    private ModelSnapshot() {}

    /** 生成不含密钥的固定模型参数。 */
    public static Map<String, Object> of(ModelProfileEntity model, ModelProviderEntity provider) {
        // 只保存提供方标识与版本，执行时须核对版本并重新解析凭据。
        var policy = new HashMap<String, Object>();
        policy.put("profileId", model.getId().toString());
        policy.put("profileVersion", model.getVersion());
        policy.put("providerId", provider.getId().toString());
        policy.put("providerVersion", provider.getVersion());
        policy.put("modelName", model.getModelName());
        policy.put("temperature", model.getTemperature());
        policy.put("maxTokens", model.getMaxTokens());
        policy.put("timeoutSeconds", model.getTimeoutSeconds());
        return policy;
    }
}
