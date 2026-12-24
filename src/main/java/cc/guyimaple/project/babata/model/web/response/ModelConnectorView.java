package cc.guyimaple.project.babata.model.web.response;

import com.fasterxml.jackson.annotation.JsonFormat;

/** 对外展示模型连接器和当前配置，不返回密钥或密文。 */
public record ModelConnectorView(
        @JsonFormat(shape = JsonFormat.Shape.STRING) Long id,
        @JsonFormat(shape = JsonFormat.Shape.STRING) Long revisionId,
        String implementation, String name, String baseUrl, boolean apiKeyConfigured,
        String modelKey, Double temperature, Integer maxTokens, int timeoutSeconds, boolean enabled, boolean available) {}
