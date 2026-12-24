package cc.guyimaple.project.babata.driver.capability.resource;

import tools.jackson.databind.JsonNode;

/** 由已安装的驱动提供离线兼容性检查，不建立连接。 */
public interface ResourceDriverDescriptor {
    /** 返回注册表中唯一的协议键。 */
    String key();

    /** 检查入口与具体操作是否兼容，不支持时抛出参数异常。 */
    void validate(JsonNode endpoint, String operation, JsonNode mapping, String effect);
}
