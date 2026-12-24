package cc.guyimaple.project.application;

import cc.guyimaple.project.babata.capability.driver.resource.DirectConnection;
import cc.guyimaple.project.babata.capability.driver.resource.DirectDriver;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 通过直连资源路径验证任务触发、写入审批和工作流字段映射。 */
class MappingFixture implements DirectDriver {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    final AtomicInteger writes = new AtomicInteger();
    final AtomicInteger reads = new AtomicInteger();

    /** 仅在测试应用注册映射驱动。 */
    public String key() {
        return "mapping";
    }

    /** 确保操作与声明的读写类型一致。 */
    public void validate(JsonNode endpoint, String operation, JsonNode mapping, String effect) {
        if (!operation.equals(effect)) throw new IllegalArgumentException();
    }

    /** 探测时只列出操作，不计入调用次数。 */
    public List<String> probe(DirectConnection connection) {
        return List.of("READ", "WRITE");
    }

    /** 统计实际调用并返回下一步需要的数值。 */
    public JsonNode invoke(DirectConnection connection, String operation, JsonNode input) {
        ("WRITE".equals(operation) ? writes : reads).incrementAndGet();
        return JSON.createObjectNode().put("next", input.get("seed").asInt() + 1);
    }
}
