package cc.guyimaple.project.agent.config;

import cc.guyimaple.project.babata.capability.BuiltinTool;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** 验证无登录上下文的本地命令行只装配内置工具。 */
class CliToolCallbackTest {
    @Test
    void exposesOnlyReadOnlyToolsWithoutLogin() {
        var tools = BuiltinTool.catalog();
        assertEquals(Set.of("current.time", "web.search"), tools.keySet());
        var time = new CliToolCallback(tools.get("current.time"));
        assertEquals("current_time", time.getToolDefinition().name());
        assertTrue(JsonMapper.builder().build().readTree(time.call("{}")).has("epochMillis"));
        var search = new CliToolCallback(tools.get("web.search"));
        assertEquals("web_search", search.getToolDefinition().name());
        assertThrows(IllegalArgumentException.class, () -> search.call("{}"));
    }
}
