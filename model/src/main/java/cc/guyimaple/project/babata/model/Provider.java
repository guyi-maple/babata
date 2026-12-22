package cc.guyimaple.project.babata.model;

import com.fasterxml.jackson.annotation.JsonFormat;

/** 展示模型提供方的公开信息，排除密钥引用。 */
public record Provider(
        @JsonFormat(shape = JsonFormat.Shape.STRING) Long id,
        String name,
        String baseUrl,
        boolean enabled) {}
