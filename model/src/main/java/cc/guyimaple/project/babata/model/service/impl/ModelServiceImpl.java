package cc.guyimaple.project.babata.model.service.impl;

import cc.guyimaple.project.babata.common.OffsetPage;
import cc.guyimaple.project.babata.common.domain.entity.ModelProfileEntity;
import cc.guyimaple.project.babata.common.domain.entity.ModelProviderEntity;
import cc.guyimaple.project.babata.common.domain.repository.ModelProfileRepository;
import cc.guyimaple.project.babata.common.domain.repository.ModelProviderRepository;
import cc.guyimaple.project.babata.model.ModelProfile;
import cc.guyimaple.project.babata.model.ProfileInput;
import cc.guyimaple.project.babata.model.Provider;
import cc.guyimaple.project.babata.model.ProviderInput;
import cc.guyimaple.project.babata.model.service.ModelService;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.function.Supplier;

/** 管理账户模型实体，按需组合提供方配置与运行凭据。 */
public class ModelServiceImpl implements ModelService {
    private final ModelProviderRepository providers;
    private final ModelProfileRepository profiles;
    private final Supplier<Long> owner;
    private final ProviderKeys keys;
    private final Set<String> allowed;

    /** 固定允许的端点集合，并初始化提供方凭据保护组件。 */
    public ModelServiceImpl(ModelProviderRepository providers,
            ModelProfileRepository profiles,
            Supplier<Long> owner,
            String encryptionKey,
            Set<String> allowed) {
        this.providers = providers;
        this.profiles = profiles;
        this.owner = owner;
        this.keys = new ProviderKeys(encryptionKey);
        this.allowed = Set.copyOf(allowed);
    }

    private static String text(String value, int limit) {
        if (value == null || value.isBlank() || value.length() > limit || value.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Invalid model configuration");
        }
        return value.strip();
    }

    private String checkedUrl(String url) {
        if (url == null || !allowed.contains(url)) throw new IllegalArgumentException("Endpoint not allowed");
        // 白名单之外仍需检查协议和附加凭据，只有回环地址允许明文连接。
        URI uri = URI.create(url);
        if (uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
                || !("https".equals(uri.getScheme()) || ("http".equals(uri.getScheme())
                && Set.of("localhost", "127.0.0.1", "[::1]").contains(uri.getHost())))) {
            throw new IllegalArgumentException("Invalid model endpoint");
        }
        return url;
    }

    /** 校验端点白名单和密钥后保存并返回公开字段。 */
    @Override
    public Provider create(ProviderInput input) {
        var provider = new ModelProviderEntity();
        provider.setOwnerId(owner.get());
        return save(provider, input);
    }

    /** 在同一事务中读取所属提供方并更新公开配置和可选密钥。 */
    @Override
    @Transactional
    public Provider update(Long id, ProviderInput input) {
        return save(providers.findByOwnerIdAndId(owner.get(), id).orElseThrow(), input);
    }

    private Provider save(ModelProviderEntity provider, ProviderInput input) {
        String url = checkedUrl(input.baseUrl());
        // 不允许将旧凭据转发到其他地址，历史记录首次保存也必须补录。
        if (input.apiKey() != null && !input.apiKey().isBlank()) {
            provider.setApiKeyCiphertext(keys.encrypt(provider.getOwnerId(), url, text(input.apiKey(), 4096)));
        } else if (provider.getApiKeyCiphertext() == null || !url.equals(provider.getBaseUrl())) {
            throw new IllegalArgumentException("API key required");
        }
        provider.setName(text(input.name(), 80));
        provider.setBaseUrl(url);
        return view(providers.save(provider));
    }

    private Provider view(ModelProviderEntity provider) {
        // 响应中只包含公开配置，密钥仅在发起调用时解密。
        return new Provider(provider.getId(), provider.getName(), provider.getBaseUrl(),
                provider.getApiKeyCiphertext() != null, provider.isEnabled());
    }

    /** 按创建时间分页读取实体并隐藏密钥内容。 */
    @Override
    public List<Provider> providers(int limit, int offset) {
        return providers.findByOwnerIdOrderByCreateAtAscId(owner.get(), new OffsetPage(limit, offset))
                .stream().map(this::view).toList();
    }

    /** 检查超时、温度和令牌范围后保存关联配置。 */
    @Override
    @Transactional
    public ModelProfile create(ProfileInput input) {
        var profile = new ModelProfileEntity();
        profile.setOwnerId(owner.get());
        return save(profile, input);
    }

    /** 保留模型主键及已有引用，仅替换当前账户可访问的模型参数。 */
    @Override
    @Transactional
    public ModelProfile update(Long id, ProfileInput input) {
        return save(profiles.findByOwnerIdAndId(owner.get(), id).orElseThrow(), input);
    }

    private ModelProfile save(ModelProfileEntity profile, ProfileInput input) {
        var temperature = input.temperature();
        var maxTokens = input.maxTokens();
        int timeout = input.timeoutSeconds() == null ? 30 : input.timeoutSeconds();
        if (input.providerId() == null || timeout < 1 || timeout > 300 || (maxTokens != null && maxTokens < 1)
                || (temperature != null && (!Double.isFinite(temperature) || temperature < 0 || temperature > 2))) {
            throw new IllegalArgumentException("Invalid model options");
        }
        // 重新验证提供方归属，防止编辑时跨账户绑定。
        provider(profile.getOwnerId(), input.providerId());
        profile.setProviderId(input.providerId());
        profile.setName(text(input.name(), 80));
        profile.setModelName(text(input.modelName(), 200));
        profile.setTemperature(temperature);
        profile.setMaxTokens(maxTokens);
        profile.setTimeoutSeconds(timeout);
        return view(profiles.save(profile));
    }

    private ModelProfile view(ModelProfileEntity p) {
        return new ModelProfile(p.getId(), p.getProviderId(), p.getName(), p.getModelName(),
                p.getTemperature(), p.getMaxTokens(), p.getTimeoutSeconds(), p.isEnabled());
    }

    /** 按创建时间和主键排序后逐项转换模型实体。 */
    @Override
    public List<ModelProfile> profiles(int limit, int offset) {
        return profiles.findByOwnerIdOrderByCreateAtAscId(owner.get(), new OffsetPage(limit, offset))
                .stream().map(this::view).toList();
    }

    private boolean configured(ModelProviderEntity provider) {
        return provider.isEnabled() && provider.getApiKeyCiphertext() != null;
    }

    private ModelProviderEntity provider(Long account, Long id) {
        return providers.findByOwnerIdAndId(account, id).filter(this::configured).orElseThrow();
    }

    /** 按账户和主键读取配置后加载提供方并构造客户端。 */
    @Override
    public ChatModel byId(Long id) {
        return resolve(profiles.findByOwnerIdAndId(owner.get(), id).orElseThrow());
    }

    /** 先查启用的模型，再核对同账户提供方的状态。 */
    @Override
    public boolean available(Long id) {
        var account = owner.get();
        return profiles.findByOwnerIdAndId(account, id).filter(ModelProfileEntity::isEnabled)
                .flatMap(p -> providers.findByOwnerIdAndId(account, p.getProviderId()))
                .filter(this::configured).isPresent();
    }

    /** 按账户与名称查询配置并在调用时解析密钥。 */
    @Override
    public ChatModel byName(String name) {
        return resolve(profiles.findByOwnerIdAndName(owner.get(), name).orElseThrow());
    }

    /** 调用模型检查非空回复，隐藏提供方错误中的敏感信息。 */
    @Override
    public boolean test(Long id) {
        try {
            var reply = byId(id).call("Reply with OK");
            return reply != null && !reply.isBlank();
        } catch (NoSuchElementException missing) {
            throw missing;
        } catch (RuntimeException failure) {
            // 提供方异常可能包含请求头和正文，仅公开检测结果。
            return false;
        }
    }

    /** 关闭提供方 SDK 隐式重试，保证每次任务重试都经过持久预算检查。 */
    @Override
    public ChatModel forTask(Long id) {
        return resolve(profiles.findByOwnerIdAndId(owner.get(), id).orElseThrow(), true);
    }

    private ChatModel resolve(ModelProfileEntity entity) {
        return resolve(entity, false);
    }

    private ChatModel resolve(ModelProfileEntity entity, boolean task) {
        // 配置和提供方必须同时启用，且属于同一账户。
        if (!entity.isEnabled()) throw new NoSuchElementException();
        var provider = provider(entity.getOwnerId(), entity.getProviderId());
        var profile = view(entity);
        var options = OpenAiChatOptions.builder().baseUrl(checkedUrl(provider.getBaseUrl()))
                .apiKey(keys.decrypt(provider.getOwnerId(), provider.getBaseUrl(), provider.getApiKeyCiphertext())).model(profile.modelName())
                .timeout(Duration.ofSeconds(profile.timeoutSeconds()));
        if (task) options.maxRetries(0);
        if (profile.temperature() != null) options.temperature(profile.temperature());
        if (profile.maxTokens() != null) options.maxTokens(profile.maxTokens());
        return OpenAiChatModel.builder().options(options.build()).build();
    }
}
