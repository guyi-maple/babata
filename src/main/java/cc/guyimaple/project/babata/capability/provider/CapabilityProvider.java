package cc.guyimaple.project.babata.capability.provider;

import cc.guyimaple.project.babata.capability.domain.dto.CapabilityDescriptor;
import cc.guyimaple.project.babata.capability.domain.dto.ProviderCall;
import cc.guyimaple.project.babata.capability.domain.dto.ProviderReceipt;
import tools.jackson.databind.JsonNode;

/** 定义能力的元数据和执行契约。 */
public interface CapabilityProvider {
    /** 提供能力版本及用于校验的输入输出模式。 */
    CapabilityDescriptor descriptor();
    /** 处理已通过模式校验的输入并返回结构化结果。 */
    JsonNode invoke(JsonNode input);
    /** 适配器显式声明当前账户是否可见。未注册实例默认不可发现。 */
    default boolean visibleTo(long owner) { return false; }

    /** 检查当前账户在提供方的资源授权，不授予新权限。 */
    default boolean authorized(long owner) { return false; }

    /** 发起一次已预留的调用，异步实现返回 ACCEPTED 和外部操作号。 */
    default ProviderReceipt start(ProviderCall call, JsonNode input) {
        return ProviderReceipt.success(invoke(input));
    }

    /** 只按原键查询，不重新发起调用。首次回执丢失时操作号可以为空。 */
    default ProviderReceipt query(ProviderCall call, String operationId) {
        throw new UnsupportedOperationException();
    }

    /** 请求取消并返回实际状态，不把请求本身当作取消成功。 */
    default ProviderReceipt cancel(ProviderCall call, String operationId) {
        throw new UnsupportedOperationException();
    }

}
