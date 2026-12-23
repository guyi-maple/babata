package cc.guyimaple.project.agent.config;

import cc.guyimaple.project.babata.capability.BuiltinTool;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import tools.jackson.databind.json.JsonMapper;

/** 本地命令行没有登录账户，只绑定无需访问账户数据的内置工具。 */
record CliToolCallback(BuiltinTool tool) implements ToolCallback {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** 与账户工具共用函数名和输入协议。 */
    @Override
    public ToolDefinition getToolDefinition() {
        return BuiltinToolCallback.definition(tool.descriptor());
    }

    /** 仅执行预先绑定的只读工具，不接受模型指定的能力标识。 */
    @Override
    public String call(String toolInput) {
        return tool.invoke(JSON.readTree(toolInput)).toString();
    }
}
