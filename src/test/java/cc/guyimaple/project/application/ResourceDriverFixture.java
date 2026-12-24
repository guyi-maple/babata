package cc.guyimaple.project.application;

import cc.guyimaple.project.babata.driver.capability.resource.ResourceDriverDescriptor;
import tools.jackson.databind.JsonNode;

/** 仅在集成测试安装的离线只读驱动描述，永不访问登记地址。 */
class ResourceDriverFixture implements ResourceDriverDescriptor {
    /** 提供两种不同类型可共同引用的测试协议。 */
    public String key() {
        return "fixture";
    }

    /** 只允许读取状态，用于验证启用时检查所有操作。 */
    public void validate(JsonNode endpoint, String operation, JsonNode mapping, String effect) {
        if (!"read".equals(operation) || !"READ".equals(effect)) throw new IllegalArgumentException();
    }
}
