package cc.guyimaple.project.agent.chat;


import cc.guyimaple.project.babata.common.domain.entity.agent.ModelProviderEntity;
import cc.guyimaple.project.babata.common.domain.repository.agent.ModelProviderRepository;
import lombok.AllArgsConstructor;

import java.util.HashMap;
import java.util.Map;

@AllArgsConstructor
public class DefaultChatProviderFactory implements ChatProviderFactory {

    private final ModelProviderRepository repository;
    private final Map<String, ChatProvider> providers = new HashMap<>();

    public ChatProvider get(String code) {
        return providers.computeIfAbsent(code, c -> {
            ModelProviderEntity provider = repository.findByCode(c);
            return new OpenAiChatProvider(provider.getCode(), provider.getUrl(), provider.getApiKey(), provider.getModel());
        });
    }

}
