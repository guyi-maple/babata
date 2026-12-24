package cc.guyimaple.project.babata.capability.domain.dto;

/** 限定能力输入或输出中指定资产字段的媒体类型、数量与单件大小。 */
public record AssetConstraint(String direction, String field, String mediaType, int minItems, int maxItems, long maxBytes) {
    /** 资产以受控引用传递，具体内容由来源按账户校验。 */
    public AssetConstraint {
        if (!("INPUT".equals(direction) || "OUTPUT".equals(direction)) || field == null || field.isBlank()
                || mediaType == null || mediaType.isBlank() || minItems < 0 || maxItems < 1
                || maxItems < minItems || maxBytes < 1) throw new IllegalArgumentException();
    }
}
