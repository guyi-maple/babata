package cc.guyimaple.project.babata.capability.provider;

import cc.guyimaple.project.babata.capability.web.response.CapabilityCandidate;
import cc.guyimaple.project.babata.capability.domain.dto.CapabilityPolicy;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** 统一候选映射，代次只参与指纹计算，不向模型或浏览器公开连接会话。 */
public final class CapabilityBinding {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(tools.jackson.databind.cfg.JsonNodeFeature.WRITE_PROPERTIES_SORTED).build();
    private CapabilityBinding() {}

    /** 摘要包含账户、资源、完整版本和接口，重连或重新声明后旧目标失效。 */
    public static CapabilityCandidate candidate(long owner, String ref, String kind, String name, String description,
            JsonNode input, JsonNode output, String status, String deviceId, String deviceName, String deviceVersion,
            String tool, CapabilityPolicy policy, Object... generation) {
        String binding = digest(owner, ref, kind, input, output, policy, deviceVersion, generation);
        return new CapabilityCandidate(ref, kind, name, description, input.deepCopy(), output.deepCopy(), status,
                policy.permissions(), deviceId, deviceName, deviceVersion, tool, policy, binding, "UNPUBLISHED", null);
    }

    /** 对结构化参数生成摘要，避免字符串拼接引起的边界歧义。 */
    public static String digest(Object... parts) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(JSON.writeValueAsBytes(parts)));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }
}
