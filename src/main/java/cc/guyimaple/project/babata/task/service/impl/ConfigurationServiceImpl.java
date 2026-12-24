package cc.guyimaple.project.babata.task.service.impl;

import cc.guyimaple.project.babata.delegation.domain.dto.ConfigurationCommand;
import cc.guyimaple.project.babata.delegation.domain.dto.ConfigurationTurn;
import cc.guyimaple.project.babata.task.domain.entity.ConfigurationEventEntity;
import cc.guyimaple.project.babata.common.exception.TaskConflict;
import cc.guyimaple.project.babata.common.pagination.OffsetPage;
import cc.guyimaple.project.babata.capability.provider.CapabilityBinding;
import cc.guyimaple.project.babata.orchestration.domain.repository.PlanDefinitionRepository;
import cc.guyimaple.project.babata.orchestration.domain.repository.PlanVersionRepository;
import cc.guyimaple.project.babata.security.domain.repository.AccountRepository;
import cc.guyimaple.project.babata.task.domain.repository.ConfigurationEventRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskRepository;
import cc.guyimaple.project.babata.capability.service.CapabilitySearch;
import cc.guyimaple.project.babata.security.service.OwnerContext;
import cc.guyimaple.project.babata.task.service.ConfigurationService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;
import java.util.*;

/** 用账户锁串行化配置事件。助手只能消费所有者对指定修订、操作和回退目标签发的一次许可。 */
@Service
@RequiredArgsConstructor
@Transactional
public class ConfigurationServiceImpl implements ConfigurationService {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Set<String> DELEGATABLE = Set.of("PUBLISH","DISABLE","ROLLBACK","BIND");
    private final OwnerContext owners;
    private final AccountRepository accounts;
    private final ConfigurationEventRepository events;
    private final ConfigurationRuntime runtime;
    private final TaskRepository tasks;
    private final PlanVersionRepository plans;
    private final PlanDefinitionRepository definitions;
    private final CapabilitySearch catalog;

    private long owner() {
        // 任务工作线程的受限身份不能进入配置面。
        if (!(SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken))
            throw new AccessDeniedException("需要用户身份");
        return owners.currentId();
    }

    /** 只接受用户端的显式命令，来源前缀不允许客户端覆盖。 */
    public Map<String,Object> command(String key, ConfigurationCommand command) {
        if (key==null || key.isBlank() || key.length()>128) throw new IllegalArgumentException();
        return apply(owner(),"USER:"+key,command,false);
    }

    /** 可信服务只传递本轮消息号，缺许可时返回草稿或说明，不产生运行。 */
    public String suggest(ConfigurationTurn turn) {
        if (turn.conversationId()<1 || turn.messageId()<1 || turn.command()==null) throw new IllegalArgumentException();
        var owner = owner();
        var command = turn.command();
        if ("LIST".equals(command.operation())) {
            // 只暴露版本引用和可用性，不将指令、密钥或凭据地址带回模型。
            var configs = events.current(owner).stream().limit(30).map(this::summary).toList();
            var models = catalog.search("model:",20).stream().filter(c -> "MODEL".equals(c.kind()))
                    .map(c -> List.of(c.name(),c.ref(),c.status())).toList();
            return JSON.writeValueAsString(Map.of("configurations",configs,"models",models));
        }
        if ("AUTHORIZE".equals(command.operation()) || "REVOKE".equals(command.operation()) || command.permit()!=null)
            return "助手不能授予或恢复权限，请由账户本人决定。";
        var view = apply(owner(),"BABATA:"+turn.conversationId()+":"+turn.messageId(),command,true);
        return JSON.writeValueAsString(view);
    }

    private Map<String,Object> apply(long owner, String key, ConfigurationCommand c, boolean assistant) {
        if (c==null || c.kind()==null || !Set.of("SKILL","AGENT","CONNECTOR","WORKFLOW").contains(c.kind())
                || c.name()==null || c.name().isBlank() || !c.name().matches("[^/\\\\\\p{Cntrl}]{1,64}")
                || !c.name().equals(c.name().strip()) || c.operation()==null || c.expected()<0
                || JSON.writeValueAsBytes(c).length>32768) throw new IllegalArgumentException();
        accounts.findLockedById(owner).orElseThrow();
        var digest = CapabilityBinding.digest(JSON.valueToTree(c));
        var prior = events.findByOwnerIdAndSourceKey(owner,key);
        if (prior.isPresent()) {
            if (!prior.get().getDigest().equals(digest)) throw new TaskConflict();
            return view(prior.get());
        }
        var latest = events.findFirstByOwnerIdAndKindAndNameOrderByRevisionDesc(owner,c.kind(),c.name());
        var revision = latest.map(ConfigurationEventEntity::getRevision).orElse(0L);
        var state = new HashMap<>(latest.map(ConfigurationEventEntity::getSnapshot).orElse(Map.of()));
        if (revision!=c.expected()) {
            // 冲突时展示当前基线，禁止用过时的授权覆盖较新的发布。
            return Map.<String,Object>of("status","CONFLICT","revision",revision,
                    "current",state.getOrDefault("draft",state.getOrDefault("published",Map.of())),
                    "requested",Objects.requireNonNullElse(c.body(),Map.of()));
        }
        var op = c.operation();
        var current = events.current(owner);
        var runtimeInfo = object(state,"runtime");
        var impact = impact(owner,state,current);
        if ("CHECK".equals(op) || "TRIAL".equals(op)) {
            var body = object(state,state.containsKey("draft") ? "draft" : "published");
            if (body.isEmpty()) throw new TaskConflict();
            var check = preview(owner,c.kind(),body,current);
            if ("TRIAL".equals(op) && check.containsKey("pin"))
                check.put("trial",runtime.trial(c.kind(),body,current));
            check.put("impact",impact);
            check.put("before",object(state,"published"));
            check.put("after",body);
            check.put("revision",revision);
            return check;
        }
        if (assistant && !"DRAFT".equals(op) && (!DELEGATABLE.contains(op) || !op.equals(state.get("permit"))
                || !Objects.equals(Objects.toString(c.rollbackTo(),null),state.get("permitTarget"))))
            return Map.of("status","NEEDS_PERMISSION","revision",revision,"message","请由本人为当前修订单独授权 "+op);
        if (!"DRAFT".equals(op) && c.body()!=null || !"AUTHORIZE".equals(op) && c.permit()!=null
                || c.rollbackTo()!=null && !"ROLLBACK".equals(op) && !"ROLLBACK".equals(c.permit()))
            throw new IllegalArgumentException();
        // 每次变更都会消耗或废止上一修订的许可。历史内容不能携带旧权限回退。
        state.remove("permit");
        state.remove("permitTarget");
        state.remove("rollbackTo");
        state.put("impact",impact);
        switch (op) {
            case "AUTHORIZE" -> {
                if (revision==0 || c.permit()==null || !DELEGATABLE.contains(c.permit())
                        || "PUBLISH".equals(c.permit()) && !state.containsKey("draft")
                        || "BIND".equals(c.permit()) && (!Boolean.TRUE.equals(state.get("enabled"))
                            || !runtimeInfo.isEmpty() || "SKILL".equals(c.kind()))) throw new TaskConflict();
                if ("ROLLBACK".equals(c.permit())) {
                    historical(owner,c);
                    state.put("permitTarget",c.rollbackTo().toString());
                }
                state.put("permit",c.permit());
            }
            case "DRAFT" -> {
                if (c.body()==null || c.body().isEmpty()) throw new IllegalArgumentException();
                var check = preview(owner,c.kind(),c.body(),current);
                if (check.containsKey("pin")) {
                    var reuse = current.stream().filter(e -> c.kind().equals(e.getKind())
                            && Boolean.TRUE.equals(e.getSnapshot().get("enabled"))
                            && check.get("pin").equals(e.getSnapshot().get("pin"))
                            && c.body().equals(e.getSnapshot().get("published"))).findFirst();
                    if (reuse.isPresent()) return Map.of("status","REUSE","configuration",summary(reuse.get()));
                }
                state.put("draft",c.body());
                state.put("visibility","OWNER");
                state.put("contract","SKILL".equals(c.kind()) ? "TEXT_REFERENCE" : "TEXT_TO_TEXT");
                state.put("check",check);
            }
            case "PUBLISH","ROLLBACK" -> {
                var rollback = "ROLLBACK".equals(op);
                var body = rollback ? historical(owner,c) : object(state,"draft");
                if (body.isEmpty()) throw new TaskConflict();
                var validation = preview(owner,c.kind(),body,current);
                if (!validation.containsKey("pin")) return validation;
                var pin = validation.get("pin");
                if (!rollback && !pin.equals(object(state,"check").get("pin"))) throw new TaskConflict();
                // 发布只产生新规格。旧绑定关闭，新版本必须重新申请执行许可。
                runtime.disable(owner,runtimeInfo);
                state.remove("runtime");
                state.remove("draft");
                state.remove("check");
                state.put("published",body);
                state.put("pin",pin);
                state.put("enabled",true);
                state.put("release",c.kind()+":"+c.name()+"@"+(revision+1));
                if (rollback) state.put("rollbackTo",c.rollbackTo());
            }
            case "BIND" -> {
                var body = object(state,"published");
                if (!Boolean.TRUE.equals(state.get("enabled")) || !runtimeInfo.isEmpty()) throw new TaskConflict();
                var validation = preview(owner,c.kind(),body,current);
                if (!validation.containsKey("pin")) return validation;
                if (!validation.get("pin").equals(state.get("pin"))) throw new TaskConflict();
                var label = c.name()+" #"+latest.orElseThrow().getId();
                state.put("runtime",runtime.bind(c.kind(),label,body,current));
            }
            case "DISABLE","REVOKE" -> {
                if (revision==0) throw new TaskConflict();
                runtime.disable(owner,runtimeInfo);
                state.remove("runtime");
                if ("DISABLE".equals(op)) state.put("enabled",false);
            }
            default -> throw new IllegalArgumentException();
        }
        var event = new ConfigurationEventEntity();
        // 与 PostgreSQL 时间精度保持一致，使首次回执与重放完全相同。
        event.setCreateAt(java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS));
        event.setOwnerId(owner);
        event.setKind(c.kind());
        event.setName(c.name());
        event.setRevision(revision+1);
        event.setOperation(op);
        event.setDigest(digest);
        event.setSourceKey(key);
        event.setSnapshot(state);
        return view(events.saveAndFlush(event));
    }

    private Map<String,Object> historical(long owner, ConfigurationCommand c) {
        if (c.rollbackTo()==null) throw new IllegalArgumentException();
        var old = events.findByOwnerIdAndKindAndNameAndRevision(owner,c.kind(),c.name(),c.rollbackTo())
                .filter(e -> Set.of("PUBLISH","ROLLBACK").contains(e.getOperation())).orElseThrow(TaskConflict::new);
        return object(old.getSnapshot(),"published");
    }

    private Map<String,Object> preview(long owner, String kind, Map<String,Object> body,
                                       List<ConfigurationEventEntity> current) {
        var check = new HashMap<String,Object>();
        try {
            check.put("pin",runtime.check(owner,kind,body,current));
            check.put("status","READY");
        } catch (NoSuchElementException missing) {
            check.put("status","BLOCKED");
            check.put("message","请在专用入口接入已有实现、配置凭据或启用指定依赖，再重新草拟。不要在对话中发送密钥。");
        }
        return check;
    }

    private Map<String,Object> impact(long owner, Map<String,Object> state, List<ConfigurationEventEntity> current) {
        var runtimeInfo = object(state,"runtime");
        var ref = (String)runtimeInfo.get("ref");
        var release = state.get("release");
        var dependents = current.stream().filter(e -> {
            var body = object(e.getSnapshot(),"published");
            return release!=null && release.equals(body.get("skill")) || ref!=null && (ref.equals(body.get("source"))
                    || body.get("steps") instanceof List<?> steps && steps.contains(ref));
        }).map(ConfigurationEventEntity::getName).toList();
        var affected = new HashSet<String>();
        if (runtimeInfo.get("taskId") instanceof String id) affected.add(id);
        if (ref!=null && ref.startsWith("agent-connector:")) {
            tasks.findByOwnerIdAndExecutorRef(owner,ref.split("@")[0]).forEach(t -> affected.add(t.getId().toString()));
            // 一次批量核对已发布图中的节点引用，避免逐个任务查图。
            var versions = plans.currentVersions(owner).stream().filter(v -> references(v.getBody(),ref))
                    .map(v -> v.getDefinitionId()).distinct().toList();
            if (!versions.isEmpty()) definitions.findAllById(versions).stream().filter(d -> d.getOwnerId()==owner)
                    .forEach(d -> affected.add(d.getTaskId().toString()));
            return Map.of("configurations",dependents,"tasks",affected.stream().sorted().toList(),"plans",versions.stream().sorted().map(Object::toString).toList());
        }
        return Map.of("configurations",dependents,"tasks",affected.stream().sorted().toList());
    }

    private boolean references(Object value, String ref) {
        if (value instanceof Map<?,?> map) return map.values().stream().anyMatch(v -> references(v,ref));
        if (value instanceof List<?> list) return list.stream().anyMatch(v -> references(v,ref));
        return ref.equals(value);
    }

    @SuppressWarnings("unchecked")
    private Map<String,Object> object(Map<String,Object> state, String key) {
        return (Map<String,Object>)state.getOrDefault(key,Map.of());
    }

    private Map<String,Object> summary(ConfigurationEventEntity event) {
        var state = event.getSnapshot();
        return Map.of("kind",event.getKind(),"name",event.getName(),"revision",event.getRevision(),
                "enabled",state.getOrDefault("enabled",false),"release",state.getOrDefault("release",""),
                "ref",object(state,"runtime").getOrDefault("ref",""));
    }

    private Map<String,Object> view(ConfigurationEventEntity event) {
        var result = new HashMap<>(summary(event));
        result.put("createdAt",event.getCreateAt().toString());
        result.put("source",event.getSourceKey());
        result.put("operation",event.getOperation());
        result.put("state",event.getSnapshot());
        result.put("id",event.getId().toString());
        return result;
    }

    /** 只读取本人各配置的最后状态，旧版引用保留在历史中。 */
    @Transactional(readOnly = true)
    public List<Map<String,Object>> list() {
        return events.current(owner()).stream().map(this::view).toList();
    }

    /** 以修订倒序分页返回历史正文、来源、影响和固定版本。 */
    @Transactional(readOnly = true)
    public List<Map<String,Object>> history(String kind, String name, int limit, int offset) {
        return events.findByOwnerIdAndKindAndNameOrderByRevisionDesc(owner(),kind,name,new OffsetPage(limit,offset))
                .stream().map(this::view).toList();
    }
}
