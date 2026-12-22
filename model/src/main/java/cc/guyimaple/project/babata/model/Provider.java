package cc.guyimaple.project.babata.model;

import java.util.UUID;

/** 展示模型提供方的公开信息，排除密钥引用。 */
public record Provider(UUID id, String name, String baseUrl, boolean enabled) {}
