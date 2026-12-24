package cc.guyimaple.project.babata.orchestration.planner;

import cc.guyimaple.project.babata.orchestration.config.CreativeProperties;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** 文件队列的受信注册表，只接受管理员提供的本地清单。 */
@Component
@ConditionalOnProperty(name={"babata.creative.directory","babata.creative.contracts"})
public final class FilePlanAdapter implements PlanAdapter {
    private final Map<String,Map<String,String>> entries;

    /** 启动时固定映射并禁止清单注册本地转换或审批执行器。 */
    public FilePlanAdapter(CreativeProperties creative) throws java.io.IOException {
        Map<String,Map<String,String>> data = JsonMapper.builder().build().readValue(Files.readString(Path.of(creative.getContracts())),
                new tools.jackson.core.type.TypeReference<>() {});
        entries = data.entrySet().stream().collect(java.util.stream.Collectors.toUnmodifiableMap(Map.Entry::getKey,e -> {
            var item = e.getValue();
            if (!item.keySet().containsAll(java.util.Set.of("field","scope","file","produces"))
                    || !java.util.Set.of("field","scope","file","produces","consumes","option","default","max").containsAll(item.keySet())
                    || !item.get("file").matches("[a-zA-Z0-9_-]+[.][a-zA-Z0-9]+")) throw new IllegalArgumentException();
            return Map.copyOf(item);
        }));
    }

    /** 仅暴露显式安装的模板。 */
    public Map<String,Map<String,String>> contracts() { return entries; }
}
