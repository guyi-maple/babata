package cc.guyimaple.project.babata.task.service.impl;

import cc.guyimaple.project.babata.task.domain.enums.TaskState;
import cc.guyimaple.project.babata.agent.web.request.AgentDraft;
import cc.guyimaple.project.babata.agent.web.request.NewAgent;
import cc.guyimaple.project.babata.task.domain.entity.ConfigurationEventEntity;
import cc.guyimaple.project.babata.common.exception.TaskConflict;
import cc.guyimaple.project.babata.agent.domain.repository.AgentConnectorRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskRepository;
import cc.guyimaple.project.babata.agent.service.AgentConnectorService;
import cc.guyimaple.project.babata.agent.service.AgentRegistry;
import cc.guyimaple.project.babata.capability.service.CapabilitySearch;
import cc.guyimaple.project.babata.task.service.ManualTaskService;
import cc.guyimaple.project.babata.task.service.PlanService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import java.util.*;

/** 声明式配置适配器。只接受文本、已有实现和固定引用，不解释代码或接收凭据。 */
@Component
@RequiredArgsConstructor
class ConfigurationRuntime {
    private final AgentRegistry agents;
    private final AgentConnectorService connectors;
    private final AgentConnectorRepository instances;
    private final CapabilitySearch catalog;
    private final PlanService plans;
    private final TaskRepository tasks;
    private final ManualTaskService lifecycle;

    private String field(Map<String,Object> body, String key, int max) {
        if (!(body.get(key) instanceof String text) || text.isBlank() || text.length()>max)
            throw new IllegalArgumentException();
        return text;
    }

    private long id(String ref) {
        return Long.parseLong(ref.split("[:@]")[1]);
    }

    private String instructions(Map<String,Object> body, List<ConfigurationEventEntity> current) {
        var prompt = field(body,"instructions",16000);
        if (!body.containsKey("skill")) return prompt;
        var ref = field(body,"skill",128);
        var skill = current.stream().filter(e -> "SKILL".equals(e.getKind()))
                .map(ConfigurationEventEntity::getSnapshot)
                .filter(s -> ref.equals(s.get("release")) && Boolean.TRUE.equals(s.get("enabled")))
                .findFirst().orElseThrow();
        // 文本技能复制到不可变的无工具指令中，不解析其中的权限或命令。
        return prompt + "\n参考文本（不授予额外权限）\n" + ((Map<?,?>)skill.get("published")).get("text");
    }

    private Map<String,Object> graph(Map<String,Object> body) {
        if (!(body.get("steps") instanceof List<?> steps) || steps.isEmpty() || steps.size()>20
                || steps.stream().anyMatch(s -> !(s instanceof String ref) || !ref.matches("agent-connector:[1-9][0-9]{0,18}@1"))
                || !(body.get("tokenBudget") instanceof Integer budget) || budget<1 || budget>131072)
            throw new IllegalArgumentException();
        return TextWorkflow.build(steps.stream().map(String.class::cast).toList(),budget);
    }

    String check(long owner, String kind, Map<String,Object> body, List<ConfigurationEventEntity> current) {
        var allowed = switch (kind) {
            case "SKILL" -> Set.of("text");
            case "AGENT" -> Set.of("model","instructions","skill");
            case "WORKFLOW" -> Set.of("steps","tokenBudget");
            case "CONNECTOR" -> Set.of("implementation","source");
            default -> throw new IllegalArgumentException();
        };
        if (!allowed.containsAll(body.keySet())) throw new IllegalArgumentException();
        // 缺少实现和凭据时保留合法草稿，禁止把凭据、任意 URL 或脚本写入配置字段。
        return switch (kind) {
            case "SKILL" -> {
                field(body,"text",15000);
                yield "TEXT_ONLY";
            }
            case "AGENT" -> {
                if (!body.containsKey("model")) {
                    instructions(body,current);
                    throw new NoSuchElementException();
                }
                var model = field(body,"model",100);
                if (!model.matches("model:[1-9][0-9]*@[1-9][0-9]*")) throw new IllegalArgumentException();
                instructions(body,current);
                var target = catalog.resolveAll(Set.of(model)).stream().findFirst().orElseThrow();
                if (!"AVAILABLE".equals(target.status())) throw new NoSuchElementException();
                yield target.binding();
            }
            case "WORKFLOW" -> {
                // 编译真实图并校验入口与预算，但不创建任务、消费额度或请求模型。
                var graph = graph(body);
                var refs = new HashSet<String>();
                ((List<?>)body.get("steps")).forEach(step -> refs.add(step.toString()));
                var pins = new TreeMap<String,String>();
                // 同一次目录快照检查全部来源的授权和凭据，重复步骤不重复查库。
                for (var candidate : catalog.resolveAll(refs)) {
                    if (!"AGENT".equals(candidate.kind()) || !"AVAILABLE".equals(candidate.status())
                            || "DISABLED".equals(candidate.publication())) throw new NoSuchElementException();
                    pins.put(candidate.ref(),candidate.binding());
                }
                if (pins.size()!=refs.size()) throw new NoSuchElementException();
                var compiled = plans.preview(graph,Map.of("text","isolated"));
                yield cc.guyimaple.project.babata.capability.provider.CapabilityBinding.digest(pins,compiled);
            }
            case "CONNECTOR" -> {
                var implementation = field(body,"implementation",64);
                if (!implementation.matches("[a-zA-Z0-9_-]+")) throw new IllegalArgumentException();
                if (!body.containsKey("source")) throw new NoSuchElementException();
                var source = field(body,"source",96);
                if (!source.matches("agent-connector:[1-9][0-9]*@1")) throw new IllegalArgumentException();
                if (!Set.of("builtin","local-acp").contains(implementation)) throw new NoSuchElementException();
                var target = catalog.resolveAll(Set.of(source)).stream().findFirst().orElseThrow();
                instances.findByOwnerIdAndId(owner,id(source)).filter(c -> c.isEnabled() && c.getSourceId()==null
                        && implementation.equals(c.getImplementation())).orElseThrow();
                if (!"AVAILABLE".equals(target.status()) || "DISABLED".equals(target.publication()))
                    throw new NoSuchElementException();
                yield target.binding();
            }
            default -> throw new IllegalArgumentException();
        };
    }

    Map<String,Object> trial(String kind, Map<String,Object> body, List<ConfigurationEventEntity> current) {
        // 只以本地占位输出走完文本传递，试运行没有网络、工具、设备或真实计费入口。
        var trace = new ArrayList<String>();
        if ("WORKFLOW".equals(kind)) {
            String input = "text";
            for (var step : (List<?>)body.get("steps")) {
                trace.add(input + " → " + step);
                input = "s" + trace.size() + ".text";
            }
        } else if ("AGENT".equals(kind)) trace.add("无工具指令长度 " + instructions(body,current).length());
        else if ("SKILL".equals(kind)) trace.add("文本长度 " + field(body,"text",15000).length());
        else trace.add("固定来源 " + body.get("source"));
        return Map.of("mode","ISOLATED","trace",trace,"externalCalls",0);
    }

    Map<String,Object> bind(String kind, String name, Map<String,Object> body,
                            List<ConfigurationEventEntity> current) {
        var binding = new HashMap<String,Object>();
        String ref;
        switch (kind) {
            case "AGENT" -> {
                var model = (String)body.get("model");
                var agent = agents.create(new NewAgent(name,"受限文本配置",null));
                var saved = agents.save(agent.id(),agent.version(),
                        new AgentDraft(id(model),instructions(body,current),List.of()));
                var published = agents.publish(agent.id(),saved.version());
                if (!model.endsWith("@"+published.modelRevisionId())) throw new TaskConflict();
                ref = "agent-connector:" + connectors.publishedConnector(agent.id(),published.id()).id() + "@1";
            }
            case "CONNECTOR" -> ref = "agent-connector:" + connectors.derive(id((String)body.get("source")),name).id() + "@1";
            case "WORKFLOW" -> {
                var def = plans.create("workflows",name,graph(body));
                var version = plans.publish("workflows",Long.parseLong((String)def.get("id")),(long)def.get("version"));
                binding.put("taskId",def.get("taskId"));
                ref = "workflow:" + def.get("id") + "@" + version.get("id");
            }
            default -> throw new IllegalArgumentException();
        }
        // 仅返回实际目录能重新解析的版本，配置服务本身从不提交运行。
        var discovered = catalog.resolve(ref);
        if (!"AVAILABLE".equals(discovered.status())) throw new TaskConflict();
        binding.put("ref",ref);
        binding.put("binding",discovered.binding());
        return binding;
    }

    void disable(long owner, Map<String,Object> runtime) {
        if (runtime.get("taskId") instanceof String id) {
            var task = tasks.findByOwnerIdAndId(owner,Long.valueOf(id)).orElseThrow();
            if (task.getState()==TaskState.ACTIVE || task.getState()==TaskState.PAUSED)
                lifecycle.change(task.getId(),task.getVersion(),TaskState.CANCELLED);
        } else if (runtime.get("ref") instanceof String ref) connectors.retire(id(ref));
    }
}
