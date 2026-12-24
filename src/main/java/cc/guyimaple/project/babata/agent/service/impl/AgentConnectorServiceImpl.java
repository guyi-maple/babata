package cc.guyimaple.project.babata.agent.service.impl;

import cc.guyimaple.project.babata.agent.domain.enums.AgentKind;
import cc.guyimaple.project.babata.common.domain.AcpTool;
import cc.guyimaple.project.babata.common.domain.AgentConnector;
import cc.guyimaple.project.babata.agent.domain.AgentHandle;
import cc.guyimaple.project.babata.common.domain.AgentInput;
import cc.guyimaple.project.babata.common.domain.AgentVersionRef;
import cc.guyimaple.project.babata.common.domain.DeviceConnector;
import cc.guyimaple.project.babata.agent.domain.ResolvedAgentDefinition;
import cc.guyimaple.project.babata.common.domain.ResumeInput;
import cc.guyimaple.project.babata.common.domain.RunContext;
import cc.guyimaple.project.babata.common.domain.RunHandle;
import cc.guyimaple.project.babata.common.domain.RunIdentificationRef;
import cc.guyimaple.project.babata.agent.web.request.AgentConnectorInput;
import cc.guyimaple.project.babata.agent.web.response.AgentConnectorView;
import cc.guyimaple.project.babata.agent.domain.entity.AgentConnectorEntity;
import cc.guyimaple.project.babata.common.pagination.OffsetPage;
import cc.guyimaple.project.babata.agent.domain.repository.AgentConnectorRepository;
import cc.guyimaple.project.babata.agent.domain.repository.AgentDefinitionRepository;
import cc.guyimaple.project.babata.agent.domain.repository.AgentVersionRepository;
import cc.guyimaple.project.babata.agent.service.AgentConnectorService;
import cc.guyimaple.project.babata.agent.service.AgentRegistry;
import cc.guyimaple.project.babata.agent.service.RunService;
import cc.guyimaple.project.babata.security.service.OwnerContext;
import java.util.*;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 管理内置智能体连接器和本地设备执行入口。 */
@Service
@RequiredArgsConstructor
public class AgentConnectorServiceImpl implements AgentConnectorService {
    private final AgentConnectorRepository instances;
    private final AgentDefinitionRepository definitions;
    private final AgentVersionRepository versions;
    private final AgentRegistry registry;
    private final RunService runtime;
    private final cc.guyimaple.project.babata.agent.runtime.ChatClientAgentFactory factory;
    private final DeviceConnector devices;
    private final OwnerContext owners;

    /** 批量匹配当前发布指针，历史自动实例仅作回显，显式创建的实例可固定旧版本。 */
    @Override
    @Transactional(readOnly = true)
    public List<AgentConnectorView> list(int limit, int offset) {
        var owner = owners.currentId();
        var page = instances.findByOwnerIdOrderByCreateAtAscId(owner, new OffsetPage(limit, offset));
        var ids = page.stream().filter(AgentConnectorEntity::isAutomatic)
                .map(AgentConnectorEntity::getAgentId).collect(Collectors.toSet());
        var current = new HashMap<Long, Long>();
        if (!ids.isEmpty()) definitions.findAllById(ids).forEach(d -> current.put(d.getId(), d.getCurrentVersionId()));
        var online = page.stream().anyMatch(c -> c.getDeviceConnectorId() != null) ? tools() : List.<AcpTool>of();
        return page.stream().map(c -> view(c, c.getDeviceConnectorId() != null
                ? supports(online, c.getDeviceConnectorId(), c.getToolId())
                : !c.isAutomatic() || c.getAgentVersionId().equals(current.get(c.getAgentId())), online)).toList();
    }

    private AgentConnectorView view(AgentConnectorEntity c, boolean ready) {
        return view(c, ready, List.of());
    }

    private AgentConnectorView view(AgentConnectorEntity c, boolean ready, List<AcpTool> tools) {
        var models = tools.stream().filter(t -> Objects.equals(c.getDeviceConnectorId(), t.deviceId())
                && t.toolId().equals(c.getToolId())).findFirst().map(AcpTool::models).orElse(List.of());
        return new AgentConnectorView(c.getId(), c.getName(), c.getImplementation(), c.getAgentId(), c.getAgentVersionId(),
                c.getDeviceConnectorId(), c.getToolId(), c.isAutomatic(), c.isEnabled(), c.isEnabled() && ready, models);
    }

    private boolean supports(List<AcpTool> tools, long id, String tool) {
        return tools.stream().anyMatch(t -> t.deviceId() == id && t.toolId().equals(tool));
    }

    /** 仅返回当前账户在线设备显式声明的 ACP 工具。 */
    @Override
    public List<AcpTool> tools() {
        return devices.tools(owners.currentId());
    }

    /** 在账户内解析目标后创建不可重定向的实例。 */
    @Override
    @Transactional
    public AgentConnectorView create(AgentConnectorInput input) {
        var owner = owners.currentId();
        if (input.name() == null || input.name().isBlank() || "Babata".equalsIgnoreCase(input.name().strip()) || input.name().length() > 160)
            throw new IllegalArgumentException();
        var name = input.name().strip();
        if ("builtin".equals(input.implementation()) && input.agentVersionId() != null
                && input.deviceConnectorId() == null && input.toolId() == null) {
            var version = versions.findById(input.agentVersionId()).filter(v -> owner.equals(v.getOwnerId())).orElseThrow();
            // 手动创建实例与配置工具共用原始连接器的启停边界。
            var origin = instances.findLockedByOwnerIdAndAgentVersionIdAndAutomaticTrue(owner,version.getId())
                    .filter(AgentConnectorEntity::isEnabled).orElseThrow();
            var row = AgentConnectorEntity.builtin(version, name, false);
            row.setSourceId(origin.getId());
            return view(instances.save(row), true);
        }
        if (!"local-acp".equals(input.implementation()) || input.agentVersionId() != null
                || input.deviceConnectorId() == null || input.toolId() == null) throw new IllegalArgumentException();
        var online = tools();
        if (!supports(online, input.deviceConnectorId(), input.toolId())) throw new NoSuchElementException();
        var row = new AgentConnectorEntity();
        row.setOwnerId(owner);
        row.setName(name);
        row.setImplementation("local-acp");
        row.setDeviceConnectorId(input.deviceConnectorId());
        row.setToolId(input.toolId());
        return view(instances.save(row), true, online);
    }

    /** 停用后保留历史引用，禁止后续启动。 */
    @Override
    @Transactional
    public AgentConnectorView enable(Long id, boolean enabled) {
        var row = instances.findLockedByOwnerIdAndId(owners.currentId(), id).orElseThrow();
        if (enabled && (row.isRetired() || row.getSourceId()!=null && instances
                .findByOwnerIdAndId(row.getOwnerId(),row.getSourceId()).filter(AgentConnectorEntity::isEnabled).isEmpty())) {
            // 已退役版本和来源失效的副本均不可由旧入口恢复。
            throw new cc.guyimaple.project.babata.agent.exception.AgentConflict();
        }
        row.setEnabled(enabled);
        if (!enabled) instances.findByOwnerIdAndSourceId(row.getOwnerId(),id).forEach(c -> c.setEnabled(false));
        if (row.getDeviceConnectorId() == null) return view(row, true);
        var online = tools();
        return view(row, supports(online, row.getDeviceConnectorId(), row.getToolId()), online);
    }

    /** 匹配在线工具，不允许在目标失效时改投其他设备。 */
    @Override
    public AgentConnectorView select(Long id) {
        var row = instances.findByOwnerIdAndId(owners.currentId(), id).filter(AgentConnectorEntity::isEnabled).orElseThrow();
        if (row.getDeviceConnectorId() == null) return view(row, true);
        var online = tools();
        if (!supports(online, row.getDeviceConnectorId(), row.getToolId())) throw new NoSuchElementException();
        return view(row, true, online);
    }

    /** 解析指定发布版本的自动连接器，并校验当前账户和启用状态。 */
    @Override
    public AgentConnectorView publishedConnector(Long agentId, Long versionId) {
        var selected = registry.select(agentId, versionId);
        var row = instances.findByOwnerIdAndAgentVersionIdAndAutomaticTrue(owners.currentId(), selected.versionId())
                .filter(AgentConnectorEntity::isEnabled).orElseThrow();
        return view(row, true);
    }

    /** 按账户查找本机设备运行，其他交互与调试运行沿用原注册表。 */
    @Override
    public void cancel(UUID id) {
        if (!devices.cancel(new RunIdentificationRef(owners.currentId(), id))) runtime.cancel(id);
    }

    /** 仅为外部助手绑定经过账户校验的设备。 */
    @Override
    public AgentConnector external(Long id) {
        var row = instances.findByOwnerIdAndId(owners.currentId(), id)
                .filter(c -> c.isEnabled() && c.getDeviceConnectorId() != null).orElseThrow();
        return devices.bind(row.getOwnerId(), row.getDeviceConnectorId(), row.getToolId());
    }

    /** 主助手没有用户定义或版本，使用系统保留标识和规划器指令。 */
    @Override
    public AgentConnector babata(Long revision, String instructions, org.springframework.ai.tool.ToolCallback taskTool) {
        var ref = new AgentVersionRef(owners.currentId(), 0L, 0L);
        return adapt(factory.babata(new ResolvedAgentDefinition(ref,
                AgentKind.CHAT_CLIENT,
                revision, instructions, List.of()), taskTool));
    }

    /** 以指定修订装配内部助手，受限执行禁用动态工具。 */
    @Override
    public AgentConnector internal(Long id, Long revision, boolean restricted, boolean graphStep) {
        var target = select(id);
        if (target.agentVersionId() == null) throw new NoSuchElementException();
        var snapshot = registry.version(target.agentId(), target.agentVersionId());
        var ref = new AgentVersionRef(owners.currentId(), target.agentId(), target.agentVersionId());
        var config = snapshot.configuration();
        var definition = new ResolvedAgentDefinition(ref, snapshot.kind(), revision,
                config.instructions(), restricted ? List.of() : config.capabilityRefs());
        return adapt(graphStep ? factory.graphStep(definition, restricted) : restricted ? factory.textOnly(definition) : factory.build(definition));
    }

    private AgentConnector adapt(AgentHandle handle) {
        return new AgentConnector() {
            /** 向内置运行时提交已固定的发布版本。 */
            public RunHandle start(AgentInput input, RunContext context) {
                return runtime.start(handle, input, context);
            }
            /** 按账户取消内置运行。 */
            public void cancel(RunHandle run) {
                runtime.cancel(run);
            }
            /** 交由内置实现校验检查点。 */
            public RunHandle resume(RunIdentificationRef run, ResumeInput input, RunContext context) {
                return runtime.resume(handle, run, input, context);
            }
        };
    }

    /** 在来源锁内复用创建校验，派生实例不会获得不同的工具或助手版本。 */
    @Transactional
    public AgentConnectorView derive(Long sourceId, String name) {
        var owner = owners.currentId();
        var source = instances.findLockedByOwnerIdAndId(owner,sourceId)
                .filter(c -> c.isEnabled() && c.getSourceId() == null).orElseThrow();
        var result = create(new AgentConnectorInput(name,source.getImplementation(),source.getAgentVersionId(),
                source.getDeviceConnectorId(),source.getToolId()));
        instances.findByOwnerIdAndId(owner,result.id()).orElseThrow().setSourceId(sourceId);
        return result;
    }

    /** 与派生操作共用行锁，永久退役当前版本并同步关闭派生副本。 */
    @Transactional
    public void retire(Long id) {
        var row = instances.findLockedByOwnerIdAndId(owners.currentId(),id).orElseThrow();
        row.setRetired(true);
        row.setEnabled(false);
        instances.findByOwnerIdAndSourceId(row.getOwnerId(),id).forEach(child -> {
            child.setEnabled(false);
            child.setRetired(true);
        });
    }
}
