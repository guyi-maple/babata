package cc.guyimaple.project.babata.capability.resource.service.impl;

import cc.guyimaple.project.api.InvalidField;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

/** 无数据库、无网络检查契约与字段映射限制。 */
class ResourceValidationTest {
    private final JsonMapper json = JsonMapper.builder().build();

    /** 允许改名和标量常量，拒绝目标冲突、未知来源与入口覆盖。 */
    @Test
    void controlledMapping() {
        var input = json.readTree("""
                {"type":"object","properties":{"x":{},"y":{}}}
                """);
        var body = json.readTree("""
                {"mapping":{"rename":{"x":"z"},"constants":{"limit":5}}}
                """);
        assertEquals(body.get("mapping"), ResourceValidation.mapping(body, input));
        for (String invalid : new String[]{
                "{\"rename\":{\"x\":\"y\"}}", "{\"rename\":{\"absent\":\"z\"}}",
                "{\"constants\":{\"url\":\"target\"}}", "{\"constants\":{\"key\":{}}}",
                "{\"rename\":{\"x\":\"z\"},\"constants\":{\"z\":3}}"}) {
            var request = json.readTree("{\"mapping\":" + invalid + "}");
            assertThrows(InvalidField.class, () -> ResourceValidation.mapping(request, input));
        }
    }

    /** 验证配置字段类型错误可定位且不返回原值。 */
    @Test
    void localSchema() {
        var schema = ResourceValidation.schema(json.readTree("""
                {"configSchema":{"type":"object","properties":{"limit":{"type":"integer"}}}}
                """), "configSchema");
        var error = assertThrows(InvalidField.class,
                () -> ResourceValidation.configuration(schema, json.readTree("{\"limit\":\"private\"}")));
        assertTrue(error.getPath().contains("limit"));
        assertFalse(error.getPath().contains("private"));
    }
}
