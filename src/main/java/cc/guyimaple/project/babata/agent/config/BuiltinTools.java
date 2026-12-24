package cc.guyimaple.project.babata.agent.config;

import cc.guyimaple.project.babata.capability.service.CapabilityDispatcher;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** 主助手和子助手共用内置工具目录。 */
@Component
@RequiredArgsConstructor
final class BuiltinTools {
    private final CapabilityDispatcher dispatcher;

    /** 仅装配当前调用链允许的内置工具。 */
    @EventListener
    public void register(InteractiveTools event) {
        dispatcher.catalog().stream().filter(tool -> event.allows(tool.descriptor().ref()))
                .forEach(tool -> event.callbacks().add(new BuiltinToolCallback(tool, dispatcher)));
    }
}
