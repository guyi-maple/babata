package cc.guyimaple.project.babata.service.impl.device;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import tools.jackson.databind.json.JsonMapper;

/** 平台定义参数白名单，客户端不能注入工具说明或脚本。 */
record DeviceOperation(String description, List<String> fields) {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    String schema() {
        var properties = fields.stream().collect(Collectors.toMap(f -> f,
                f -> Map.of("type", "string", "maxLength", 2048)));
        return JSON.writeValueAsString(Map.of("type", "object", "required", fields,
                "properties", properties, "additionalProperties", false));
    }
}
