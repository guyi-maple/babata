package cc.guyimaple.project.babata.model;

import com.fasterxml.jackson.annotation.JsonProperty;

/** 封装提供方名称、受信地址及仅供写入的 API Key。 */
public record ProviderInput(String name, String baseUrl,
        @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
        String apiKey) {
    /** 防止记录请求对象时输出凭据。 */
    @Override
    public String toString() {
        return "ProviderInput[apiKey=***]";
    }
}
