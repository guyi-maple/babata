package cc.guyimaple.project.babata.capability.resource.driver;

import cc.guyimaple.project.babata.capability.resource.ResourceDriverDescriptor;
import tools.jackson.databind.JsonNode;
import java.util.List;

/** 通过已受控解析的入口执行协议，不接收模型指定的连接参数。 */
public interface DirectDriver extends ResourceDriverDescriptor {
    /** 只检查可达性和枚举候选，不执行业务操作。 */
    List<String> probe(DirectConnection connection);

    /** 调用已绑定操作并返回待校验的协议输出。 */
    JsonNode invoke(DirectConnection connection, String operation, JsonNode arguments);

    /** 返回驱动实际可接受的输入契约，使规划与提交预检遵守相同限制。 */
    default JsonNode inputSchema(JsonNode declared) {
        return declared;
    }
}
