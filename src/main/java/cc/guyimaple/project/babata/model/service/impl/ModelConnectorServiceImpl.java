package cc.guyimaple.project.babata.model.service.impl;

import cc.guyimaple.project.babata.security.domain.repository.AccountRepository;
import cc.guyimaple.project.babata.model.connector.ModelConnector;
import cc.guyimaple.project.babata.model.connector.OpenAiCompatibleConnector;
import cc.guyimaple.project.babata.model.web.request.ModelConnectorInput;
import cc.guyimaple.project.babata.model.web.response.ModelConnectorView;
import cc.guyimaple.project.babata.model.domain.entity.ModelConnectorEntity;
import cc.guyimaple.project.babata.model.domain.entity.ModelRevisionEntity;
import cc.guyimaple.project.babata.common.pagination.OffsetPage;
import cc.guyimaple.project.babata.model.domain.repository.ModelConnectorRepository;
import cc.guyimaple.project.babata.model.domain.repository.ModelRevisionRepository;
import cc.guyimaple.project.babata.model.service.ModelConnectorService;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/** 管理模型实例、不可变修订及运行时凭据。 */
public class ModelConnectorServiceImpl implements ModelConnectorService {
    private final ModelRevisionRepository revisions;
    private final ModelConnectorRepository connectors;
    private final AccountRepository accounts;
    private final Supplier<Long> owner;
    private final ProviderKeys keys;
    private final Set<String> allowed;

    /** 固定允许的端点集合，并初始化提供方凭据保护组件。 */
    public ModelConnectorServiceImpl(ModelRevisionRepository revisions,
            ModelConnectorRepository connectors,
            AccountRepository accounts,
            Supplier<Long> owner,
            String encryptionKey,
            Set<String> allowed) {
        this.revisions = revisions;
        this.connectors = connectors;
        this.accounts = accounts;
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

    /** 在同一事务中创建实例和初始修订。 */
    @Override
    @Transactional
    public ModelConnectorView create(ModelConnectorInput input) {
        var connector = new ModelConnectorEntity();
        connector.setOwnerId(owner.get());
        return save(connector, input);
    }

    /** 只更新当前账户的实例，保留已发布版本引用的旧修订。 */
    @Override
    @Transactional
    public ModelConnectorView update(Long id, ModelConnectorInput input) {
        return save(connectors.findByOwnerIdAndId(owner.get(), id).orElseThrow(), input);
    }

    private ModelConnectorView save(ModelConnectorEntity connector, ModelConnectorInput input) {
        var url = checkedUrl(input.baseUrl());
        var temperature = input.temperature();
        var maxTokens = input.maxTokens();
        int timeout = input.timeoutSeconds() == null ? 30 : input.timeoutSeconds();
        if ((input.implementation() != null && !"openai-compatible".equals(input.implementation()))
                || timeout < 1 || timeout > 300 || (maxTokens != null && maxTokens < 1)
                || (temperature != null && (!Double.isFinite(temperature) || temperature < 0 || temperature > 2))) {
            throw new IllegalArgumentException("Invalid model options");
        }
        var revision = new ModelRevisionEntity();
        revision.setOwnerId(connector.getOwnerId());
        revision.setBaseUrl(url);
        revision.setModelKey(text(input.modelKey(), 200));
        revision.setTemperature(temperature);
        revision.setMaxTokens(maxTokens);
        revision.setTimeoutSeconds(timeout);
        // 密文绑定账户与地址。仅同一实例、同一地址允许留空沿用。
        if (input.apiKey() != null && !input.apiKey().isBlank()) {
            revision.setApiKeyCiphertext(keys.encrypt(connector.getOwnerId(), url, text(input.apiKey(), 4096)));
        } else {
            if (connector.getRevisionId() == null) throw new IllegalArgumentException("API key required");
            var previous = revisions.findByOwnerIdAndId(connector.getOwnerId(), connector.getRevisionId()).orElseThrow();
            if (!url.equals(previous.getBaseUrl()) || previous.getApiKeyCiphertext() == null) {
                throw new IllegalArgumentException("API key required");
            }
            revision.setApiKeyCiphertext(previous.getApiKeyCiphertext());
        }
        connector.setName(text(input.name(), 80));
        if (input.enabled() != null) connector.setEnabled(input.enabled());
        // 先分配实例标识，追加修订后再切换指针，乐观锁冲突时整体回滚。
        if (connector.getId() == null) connectors.save(connector);
        revision.setConnectorId(connector.getId());
        revisions.saveAndFlush(revision);
        connector.setRevisionId(revision.getId());
        return view(connector, revision);
    }

    private ModelConnectorView view(ModelConnectorEntity c, ModelRevisionEntity r) {
        return new ModelConnectorView(c.getId(), r.getId(), "openai-compatible", c.getName(), r.getBaseUrl(),
                r.getApiKeyCiphertext() != null, r.getModelKey(), r.getTemperature(), r.getMaxTokens(),
                r.getTimeoutSeconds(), c.isEnabled(),
                c.isEnabled() && r.getApiKeyCiphertext() != null && allowed.contains(r.getBaseUrl()));
    }

    /** 每页批量读取当前修订，按实例顺序组装脱敏响应。 */
    @Override
    @Transactional(readOnly = true)
    public List<ModelConnectorView> list(int limit, int offset) {
        return views(connectors.findByOwnerIdOrderByCreateAtAscId(owner.get(), new OffsetPage(limit, offset)));
    }

    private List<ModelConnectorView> views(List<ModelConnectorEntity> page) {
        if (page.isEmpty()) return List.of();
        var ids = page.stream().map(ModelConnectorEntity::getRevisionId).collect(Collectors.toSet());
        var configs = revisions.findAllById(ids).stream()
                .collect(Collectors.toMap(ModelRevisionEntity::getId, Function.identity()));
        return page.stream().map(c -> view(c, configs.get(c.getRevisionId()))).toList();
    }

    /** 校验实例与凭据可用后返回当前修订。 */
    @Override
    public Long currentRevision(Long id) {
        var account = owner.get();
        // 未明确选择时优先使用账户偏好，首次使用按创建顺序选择可用连接器。
        if (id == null) {
            var selected = accounts.findById(account).orElseThrow().selectedModelId();
            var available = views(connectors.findByOwnerIdOrderByCreateAtAscId(account,
                    org.springframework.data.domain.Pageable.unpaged())).stream()
                    .filter(ModelConnectorView::available).toList();
            // 偏好被停用后与对话选择器一致，使用第一个仍可用的模型。
            return available.stream().filter(model -> model.id().equals(selected)).findFirst()
                    .orElseGet(available::getFirst).revisionId();
        }
        var connector = connectors.findByOwnerIdAndId(account, id).filter(ModelConnectorEntity::isEnabled).orElseThrow();
        return configured(account, connector.getRevisionId()).getId();
    }

    private ModelRevisionEntity configured(Long account, Long id) {
        return revisions.findByOwnerIdAndId(account, id)
                .filter(r -> r.getApiKeyCiphertext() != null && allowed.contains(r.getBaseUrl())).orElseThrow();
    }

    /** 交互执行使用指定修订，允许客户端正常重试。 */
    @Override
    public ModelConnector byRevision(Long revisionId) {
        return resolve(revisionId, false);
    }

    /** 持久任务关闭客户端重试，防止重复计费。 */
    @Override
    public ModelConnector forTask(Long revisionId) {
        return resolve(revisionId, true);
    }

    private ModelConnector resolve(Long revisionId, boolean task) {
        var account = owner.get();
        var revision = configured(account, revisionId);
        var id = revision.getConnectorId();
        var url = checkedUrl(revision.getBaseUrl());
        // 流式订阅可能跨线程，捕获已认证的账户编号，不依赖订阅线程的安全上下文。
        return OpenAiCompatibleConnector.connect(url, keys.decrypt(account, url, revision.getApiKeyCiphertext()),
                revision.getModelKey(), revision.getTemperature(), revision.getMaxTokens(),
                revision.getTimeoutSeconds(), task,
                () -> connectors.findByOwnerIdAndId(account, id).filter(ModelConnectorEntity::isEnabled).isPresent());
    }

    /** 仅返回连通性结果，隐藏上游错误中的敏感信息。 */
    @Override
    public boolean test(Long id) {
        var revision = currentRevision(id);
        try {
            var reply = byRevision(revision).call("Reply with OK");
            return reply != null && !reply.isBlank();
        } catch (RuntimeException failure) {
            return false;
        }
    }
}
