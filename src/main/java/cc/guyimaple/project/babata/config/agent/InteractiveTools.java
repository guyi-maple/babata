package cc.guyimaple.project.babata.config.agent;

import java.util.function.BooleanSupplier;
import java.util.List;
import org.springframework.ai.tool.ToolCallback;

/** 构建智能体时同步收集本账户的在线工具，快照仅供本次调用使用。 */
public record InteractiveTools(long owner, BooleanSupplier active, List<ToolCallback> callbacks) {}
