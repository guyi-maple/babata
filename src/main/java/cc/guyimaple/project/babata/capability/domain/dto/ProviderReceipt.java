package cc.guyimaple.project.babata.capability.domain.dto;

import tools.jackson.databind.JsonNode;

/** 同步输出或异步回执。外部编号由适配器返回，未知结果只能查询。 */
public record ProviderReceipt(String status, String operationId, JsonNode output) {
    /** 将同步结果映射为成功回执。 */
    public static ProviderReceipt success(JsonNode output) {
        return new ProviderReceipt("SUCCEEDED", null, output);
    }
}
