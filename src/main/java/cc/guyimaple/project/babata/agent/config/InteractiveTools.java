package cc.guyimaple.project.babata.agent.config;

import java.util.function.BooleanSupplier;
import java.util.List;
import java.util.Set;
import java.util.HashSet;
import java.util.ArrayList;
import org.springframework.ai.tool.ToolCallback;

/** 构建智能体时同步收集本账户的在线工具，快照仅供本次调用使用。 */
public record InteractiveTools(long owner, long agentId, long modelRevision, List<String> refs,
                               BooleanSupplier active, List<ToolCallback> callbacks, Set<Long> ancestors) {
    /** 为一次根调用创建空的祖先集合。 */
    public InteractiveTools(long owner, long agentId, long modelRevision, List<String> refs,
                            BooleanSupplier active, List<ToolCallback> callbacks) {
        this(owner, agentId, modelRevision, refs, active, callbacks, Set.of());
    }

    /** 每次委派创建独立的路径快照和工具列表，禁止回到当前调用链中的助手。 */
    public InteractiveTools child(long id, List<String> selected) {
        if (id == agentId || ancestors.contains(id)) throw new IllegalArgumentException("Recursive delegation");
        var path = new HashSet<>(ancestors);
        path.add(agentId);
        return new InteractiveTools(owner, id, modelRevision, selected.stream().filter(this::allows).toList(),
                active, new ArrayList<>(), Set.copyOf(path));
    }

    /** 系统保留标识只由服务端构建。 */
    public boolean babata() {
        return agentId == 0;
    }

    /** 仅向普通助手提供明确选择的能力，主助手仍受各来源授权检查。 */
    public boolean allows(String ref) {
        return babata() || refs.contains(ref);
    }
}
