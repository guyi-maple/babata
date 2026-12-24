package cc.guyimaple.project.babata.agent.service.impl;

import cc.guyimaple.project.babata.agent.domain.AgentFactory;
import cc.guyimaple.project.babata.agent.domain.AgentHandle;
import cc.guyimaple.project.babata.agent.domain.enums.AgentKind;
import cc.guyimaple.project.babata.common.domain.AgentVersionRef;
import cc.guyimaple.project.babata.agent.domain.ResolvedAgentDefinition;
import cc.guyimaple.project.babata.agent.web.response.AgentDefinition;
import cc.guyimaple.project.babata.agent.web.request.AgentDraft;
import cc.guyimaple.project.babata.agent.domain.dto.AgentSelection;
import cc.guyimaple.project.babata.agent.web.request.NewAgent;
import cc.guyimaple.project.babata.agent.web.response.PublishedAgent;
import cc.guyimaple.project.babata.agent.domain.entity.AgentConnectorEntity;
import cc.guyimaple.project.babata.agent.domain.entity.AgentDefinitionEntity;
import cc.guyimaple.project.babata.agent.domain.entity.AgentDraftEntity;
import cc.guyimaple.project.babata.agent.domain.entity.AgentVersionEntity;
import cc.guyimaple.project.babata.agent.exception.AgentConflict;
import cc.guyimaple.project.babata.common.pagination.OffsetPage;
import cc.guyimaple.project.babata.agent.domain.repository.AgentConnectorRepository;
import cc.guyimaple.project.babata.agent.domain.repository.AgentDefinitionRepository;
import cc.guyimaple.project.babata.agent.domain.repository.AgentDraftRepository;
import cc.guyimaple.project.babata.agent.domain.repository.AgentVersionRepository;
import cc.guyimaple.project.babata.agent.service.AgentRegistry;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.NoSuchElementException;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/** 在定义行锁保护下管理草稿、不可变快照和版本指针。 */
public class AgentRegistryImpl implements AgentRegistry {
    private final AgentDefinitionRepository definitions;
    private final AgentDraftRepository drafts;
    private final AgentConnectorRepository connectors;
    private final AgentVersionRepository versions;
    private final Supplier<Long> owner;
    private final Function<Long, Long> currentRevision;
    private final List<AgentFactory> factories;

    /** 绑定账户和模型查询，并复制已注册的智能体工厂。 */
    public AgentRegistryImpl(AgentDefinitionRepository definitions,
            AgentDraftRepository drafts,
            AgentVersionRepository versions, AgentConnectorRepository connectors,
            Supplier<Long> owner,
            Function<Long, Long> currentRevision,
            List<AgentFactory> factories) {
        this.definitions = definitions;
        this.drafts = drafts;
        this.versions = versions;
        this.connectors = connectors;
        this.owner = owner;
        this.currentRevision = currentRevision;
        this.factories = List.copyOf(factories);
    }

    /** 在当前账户下读取定义并核对指定版本，未指定时固定当前发布版本。 */
    @Override
    @Transactional(readOnly = true)
    public AgentSelection select(Long id, Long versionId) {
        var account = owner.get();
        var agent = definitions.findByOwnerIdAndId(account, id).orElseThrow();
        var selected = versionId == null ? agent.getCurrentVersionId() : versionId;
        if (selected == null) throw new NoSuchElementException();
        versions.findByOwnerIdAndAgentIdAndId(account, id, selected).orElseThrow();
        return new AgentSelection(id, selected, agent.getName());
    }

    /** 按创建时间分页并批量匹配已有草稿的定义。 */
    @Override
    public List<AgentDefinition> list(int limit, int offset) {
        var account = owner.get();
        var page = definitions.findByOwnerIdOrderByCreateAtAscId(account, new OffsetPage(limit, offset));
        if (page.isEmpty()) return List.of();
        // 批量查询本页草稿，避免每个智能体单独访问数据库。
        var ids = page.stream().map(AgentDefinitionEntity::getId).collect(Collectors.toSet());
        var editing = drafts.findByOwnerIdAndAgentIdIn(account, ids).stream()
                .map(AgentDraftEntity::getAgentId).collect(Collectors.toSet());
        return page.stream().map(a -> view(a, editing.contains(a.getId()))).toList();
    }

    private AgentDefinition view(AgentDefinitionEntity a, boolean editing) {
        return new AgentDefinition(a.getId(), a.getName(), a.getDescription(), AgentKind.valueOf(a.getKind()),
                a.getCurrentVersionId(), a.getVersion(), editing);
    }

    /** 按账户加载定义并补充草稿状态。 */
    @Override
    public AgentDefinition get(Long id) {
        var account = owner.get();
        return view(definitions.findByOwnerIdAndId(account, id).orElseThrow(),
                drafts.findByOwnerIdAndAgentId(account, id).isPresent());
    }

    /** 检查工厂支持情况后保存初始定义。 */
    @Transactional
    @Override
    public AgentDefinition create(NewAgent input) {
        var kind = input.kind() == null ? AgentKind.CHAT_CLIENT : input.kind();
        if (input.name() == null || input.name().isBlank() || input.name().length() > 100
                || (input.description() != null && input.description().length() > 2000)) {
            throw new IllegalArgumentException("Invalid agent");
        }
        factory(kind);
        var row = new AgentDefinitionEntity();
        row.setOwnerId(owner.get());
        row.setName(input.name().strip());
        row.setDescription(input.description() == null ? "" : input.description());
        row.setKind(kind.name());
        return view(definitions.save(row), false);
    }

    private AgentDefinitionEntity lock(Long account, Long id, long expected) {
        // 先锁定定义再核对客户端版本，草稿和发布操作共享这一把锁。
        var row = definitions.findLockedByOwnerIdAndId(account, id).orElseThrow();
        if (row.getVersion() != expected) throw new AgentConflict();
        // 在同一事务中递增，后续校验失败时随业务变更一起回滚。
        row.setVersion(expected + 1);
        return row;
    }

    private AgentDraft configuration(AgentDraftEntity draft) {
        return new AgentDraft(draft.getModelConnectorId(), draft.getInstructions(), draft.getCapabilityRefs());
    }

    /** 读取所属账户的草稿并还原能力引用列表。 */
    @Override
    public AgentDraft draft(Long id) {
        return configuration(drafts.findByOwnerIdAndAgentId(owner.get(), id).orElseThrow());
    }

    /** 锁定定义并验证模型和工具后新增或更新草稿。 */
    @Transactional
    @Override
    public AgentDefinition save(Long id, long expected, AgentDraft draft) {
        var account = owner.get();
        var definition = lock(account, id, expected);
        currentRevision.apply(draft.modelConnectorId());
        var row = drafts.findByOwnerIdAndAgentId(account, id).orElseGet(AgentDraftEntity::new);
        row.setAgentId(id);
        row.setOwnerId(account);
        row.setModelConnectorId(draft.modelConnectorId());
        row.setInstructions(draft.instructions());
        row.setCapabilityRefs(draft.capabilityRefs());
        drafts.save(row);
        return view(definition, true);
    }

    /** 在同一事务内追加快照、切换当前版本并删除草稿。 */
    @Transactional
    @Override
    public PublishedAgent publish(Long id, long expected) {
        var account = owner.get();
        var definition = lock(account, id, expected);
        var draft = drafts.findByOwnerIdAndAgentId(account, id).orElseThrow(AgentConflict::new);
        var config = configuration(draft);
        var revision = currentRevision.apply(config.modelConnectorId());
        // 从最后发布的版本递增，回滚激活指针不会重用版本号。
        var latest = versions.findByOwnerIdAndAgentIdOrderByVersionNoDesc(account, id, new OffsetPage(1, 0));
        var snapshot = new AgentVersionEntity();
        snapshot.setVersionNo(latest.isEmpty() ? 1 : latest.getFirst().getVersionNo() + 1);
        snapshot.setOwnerId(account);
        snapshot.setAgentId(id);
        snapshot.setKind(definition.getKind());
        snapshot.setModelRevisionId(revision);
        snapshot.setModelConnectorId(config.modelConnectorId());
        snapshot.setInstructions(config.instructions());
        snapshot.setCapabilityRefs(config.capabilityRefs());
        // 先落库不可变快照，再切换外键并删除草稿，任一步失败均回滚。
        versions.saveAndFlush(snapshot);
        // 默认实例与发布版本同时提交，回滚激活指针时复用原实例。
        connectors.save(AgentConnectorEntity.builtin(snapshot, definition.getName(), true));
        definition.setCurrentVersionId(snapshot.getId());
        drafts.delete(draft);
        return published(snapshot);
    }

    /** 锁定定义并重新校验目标快照的模型。 */
    @Transactional
    @Override
    public AgentDefinition activate(Long id, Long version, long expected) {
        var account = owner.get();
        var definition = lock(account, id, expected);
        currentRevision.apply(version(id, version).configuration().modelConnectorId());
        definition.setCurrentVersionId(version);
        return view(definition, drafts.findByOwnerIdAndAgentId(account, id).isPresent());
    }

    private PublishedAgent published(AgentVersionEntity row) {
        var config = new AgentDraft(row.getModelConnectorId(), row.getInstructions(), row.getCapabilityRefs());
        return new PublishedAgent(row.getId(), row.getAgentId(), row.getVersionNo(), AgentKind.valueOf(row.getKind()),
                row.getModelRevisionId(), config, row.getCreateAt());
    }

    /** 按版本号倒序分页并将实体还原为发布快照。 */
    @Override
    public List<PublishedAgent> versions(Long id, int limit, int offset) {
        return versions.findByOwnerIdAndAgentIdOrderByVersionNoDesc(owner.get(), id, new OffsetPage(limit, offset))
                .stream().map(this::published).toList();
    }

    /** 按账户、智能体和版本三项条件定位快照。 */
    @Override
    public PublishedAgent version(Long id, Long version) {
        return published(versions.findByOwnerIdAndAgentIdAndId(owner.get(), id, version).orElseThrow());
    }

    private AgentFactory factory(AgentKind kind) {
        return factories.stream().filter(f -> f.supports(kind)).findFirst().orElseThrow();
    }

    /** 核验所有者并交由匹配种类的工厂构造句柄。 */
    @Override
    public AgentHandle resolve(AgentVersionRef ref) {
        if (!ref.ownerId().equals(owner.get())) throw new NoSuchElementException();
        var snapshot = version(ref.agentId(), ref.versionId());
        var draft = snapshot.configuration();
        var definition = new ResolvedAgentDefinition(ref, snapshot.kind(),
                snapshot.modelRevisionId(), draft.instructions(), draft.capabilityRefs());
        return factory(definition.kind()).build(definition);
    }
}
