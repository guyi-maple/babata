package cc.guyimaple.project.agent.chat;


import cc.guyimaple.project.babata.common.domain.entity.agent.ModelProviderEntity;
import cc.guyimaple.project.babata.common.domain.repository.agent.ModelProviderRepository;
import lombok.AllArgsConstructor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.session.advisor.SessionAdvisors;
import org.springframework.util.CollectionUtils;

import java.util.List;
import java.util.Map;

@AllArgsConstructor
public class DefaultChatModelFactory implements ChatModelFactory {

    private final ModelProviderRepository repository;

    public ChatClient get(String code, String conversationId, List<String> system, Map<String, String> params) {
        ModelProviderEntity entity = repository.findByCode(code);
        var builder = ChatClient.builder(OpenAiChatModel.builder()
                        .options(OpenAiChatOptions.builder()
                                .baseUrl(entity.getUrl())
                                .apiKey(entity.getApiKey())
                                .model(entity.getModel())
                                .build())
                .build());
        if (!CollectionUtils.isEmpty(system)) {
            builder.defaultSystem(sys -> {
                sys.text(String.join("\n", system));
                if (!CollectionUtils.isEmpty(params)) {
                    params.forEach(sys::param);
                }
            });
        }
        return builder
                .defaultAdvisors(SessionAdvisors.session(conversationId))
                .build();
    }

}
