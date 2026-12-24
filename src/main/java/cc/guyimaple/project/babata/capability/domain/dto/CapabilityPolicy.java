package cc.guyimaple.project.babata.capability.domain.dto;

import java.util.List;

/** 声明可信适配器提供的资源和执行边界，不能由调用输入覆盖。 */
public record CapabilityPolicy(String provider, String resource, List<AssetConstraint> assets,
        String effect, String risk, List<String> permissions, String mode, int timeoutSeconds,
        boolean idempotent, boolean queryable, boolean cancellable, String recovery) {
    /** 冻结集合并拒绝无法查询的异步定义。 */
    public CapabilityPolicy {
        assets = List.copyOf(assets);
        permissions = List.copyOf(permissions);
        if (provider == null || provider.isBlank() || resource == null || resource.isBlank()
                || !List.of("READ_ONLY","SIDE_EFFECT","INFERENCE").contains(effect)
                || !List.of("LOW","MEDIUM","HIGH").contains(risk)
                || !List.of("SYNC","ASYNC").contains(mode) || timeoutSeconds <= 0
                || recovery == null || recovery.isBlank()
                || "ASYNC".equals(mode) && !queryable) throw new IllegalArgumentException();
    }

    /** 为平台内置只读工具生成固定策略。 */
    public static CapabilityPolicy builtin(String code) {
        return new CapabilityPolicy("builtin", code, List.of(), "READ_ONLY", "LOW", List.of(),
                "SYNC", 30, true, false, false, "REPLAY_RECEIPT");
    }
}
