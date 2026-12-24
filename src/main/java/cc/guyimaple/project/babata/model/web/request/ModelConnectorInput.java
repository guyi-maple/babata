package cc.guyimaple.project.babata.model.web.request;

import com.fasterxml.jackson.annotation.JsonProperty;

/** 一次提交模型端点、只写凭据和推理参数。 */
public record ModelConnectorInput(String implementation, String name, String baseUrl,
        @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) String apiKey,
        String modelKey, Double temperature, Integer maxTokens, Integer timeoutSeconds, Boolean enabled) {
    /** 避免请求对象被记录时泄露密钥。 */
    @Override
    public String toString() {
        return "ModelConnectorInput[apiKey=***]";
    }
}
