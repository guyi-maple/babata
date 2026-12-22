package cc.guyimaple.project.agent;

import org.springframework.core.Ordered;

public interface AgentFactory extends Ordered {

    @Override
    default int getOrder() {
        return 0;
    }

    String forType();

    Agent create(String code, String conversationId, String modelKey);

}
