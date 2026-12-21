package cc.guyimaple.project.agent.chat;


import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public class DefaultChatProviderFactory implements ChatProviderFactory {

    private final Map<String, ChatProvider> providers = new HashMap<>();
    public DefaultChatProviderFactory(List<ChatProvider> providers) {
        providers.forEach(provider -> this.providers.put(provider.getCode(), provider));
    }

    public ChatProvider get(String code) {
        return Optional.ofNullable(this.providers.get(code))
                .orElseThrow(() -> new RuntimeException(String.format("model provider [%s] not found", code)));
    }

}
