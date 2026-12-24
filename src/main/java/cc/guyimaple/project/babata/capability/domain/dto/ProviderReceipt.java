package cc.guyimaple.project.babata.capability.domain.dto;

import tools.jackson.databind.JsonNode;

/** 记录同步派发的状态及输出。 */
public record ProviderReceipt(String status, JsonNode output) {
    /** 将同步结果映射为成功回执。 */
    public static ProviderReceipt success(JsonNode output) {
        return new ProviderReceipt("SUCCEEDED", output);
    }
}
