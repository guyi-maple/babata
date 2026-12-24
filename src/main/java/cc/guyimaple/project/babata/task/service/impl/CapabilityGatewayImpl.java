package cc.guyimaple.project.babata.task.service.impl;

import cc.guyimaple.project.babata.security.auth.TaskAuthentication;
import cc.guyimaple.project.babata.task.domain.enums.ExecutionState;
import cc.guyimaple.project.babata.common.domain.StepAttempt;
import cc.guyimaple.project.babata.task.domain.StepOutcome;
import cc.guyimaple.project.babata.capability.domain.dto.CapabilityCandidate;
import cc.guyimaple.project.babata.capability.domain.dto.ProviderCall;
import cc.guyimaple.project.babata.capability.domain.dto.ProviderReceipt;
import cc.guyimaple.project.babata.task.domain.entity.GatewayCallEntity;
import cc.guyimaple.project.babata.task.domain.entity.GatewayPublicationEntity;
import cc.guyimaple.project.babata.common.exception.TaskConflict;
import cc.guyimaple.project.babata.capability.provider.BuiltinTool;
import cc.guyimaple.project.babata.capability.provider.CapabilityBinding;
import cc.guyimaple.project.babata.capability.provider.CapabilityProvider;
import cc.guyimaple.project.babata.security.domain.repository.AccountRepository;
import cc.guyimaple.project.babata.task.domain.repository.GatewayCallRepository;
import cc.guyimaple.project.babata.task.domain.repository.GatewayPublicationRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskRunRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskStepRepository;
import cc.guyimaple.project.babata.capability.service.CapabilitySearch;
import cc.guyimaple.project.babata.device.service.impl.DeviceTools;
import cc.guyimaple.project.babata.security.service.OwnerContext;
import cc.guyimaple.project.babata.task.service.CapabilityGateway;
import cc.guyimaple.project.babata.task.service.ManualTaskService;
import cc.guyimaple.project.babata.task.service.PlanService;
import cc.guyimaple.project.babata.task.service.TaskRunService;
import org.springframework.security.core.context.SecurityContextHolder;
import static cc.guyimaple.project.babata.orchestration.planner.PlanBindings.validate;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.util.*;

/** 以账户、目标指纹和发布修订冻结一次调用。外部请求在预留提交后执行。 */
@Service
@RequiredArgsConstructor
public class CapabilityGatewayImpl implements CapabilityGateway {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final Clock clock;
    private final OwnerContext owners;
    private final AccountRepository accounts;
    private final GatewayPublicationRepository publications;
    private final GatewayCallRepository calls;
    private final TransactionTemplate transactions;
    private final CapabilitySearch search;
    private final List<CapabilityProvider> providers;
    private final DeviceTools devices;
    private final cc.guyimaple.project.babata.device.service.DeviceService deviceService;
    private final ManualTaskService tasks;
    private final TaskStepRepository steps;
    private final TaskRunRepository history;
    private final TaskRepository records;
    private final TaskRunService runs;
    private final PlanService plans;
    private final cc.guyimaple.project.babata.capability.service.resource.ResourceExecution resources;

    /** 已撤下的来源仍能查询和关闭历史授权。 */
    public List<Map<String,Object>> publications() {
        return publications.findByOwnerId(owners.currentId()).stream().map(this::publication).toList();
    }

    private Map<String,Object> publication(GatewayPublicationEntity row) {
        var result = new java.util.HashMap<String,Object>();
        result.put("ref", row.getRef());
        result.put("binding", row.getBinding());
        result.put("revision", row.getRevision());
        result.put("enabled", row.isEnabled());
        return result;
    }

    /** 发布必须命中当前来源，停用允许来源已经移除。 */
    @Transactional
    public Map<String,Object> publish(JsonNode body) {
        long owner = owners.currentId();
        var ref = field(body,"ref");
        var binding = field(body,"binding");
        if (BuiltinTool.isDefault(ref) || !body.propertyNames().equals(Set.of("ref","binding","revision","enabled")))
            throw new IllegalArgumentException();
        if (!body.path("enabled").isBoolean() || !body.path("revision").isIntegralNumber()
                || !body.get("revision").canConvertToLong()) throw new IllegalArgumentException();
        accounts.findLockedById(owner).orElseThrow();
        var row = publications.findLockedByOwnerIdAndRef(owner,ref).orElseGet(GatewayPublicationEntity::new);
        if (row.getRevision() != body.get("revision").asLong()) throw new TaskConflict();
        boolean enable = body.get("enabled").asBoolean();
        if (enable) {
            target(ref,binding);
            row.setOwnerId(owner);
            row.setRef(ref);
            row.setBinding(binding);
        } else if (!binding.equals(row.getBinding())) throw new TaskConflict();
        // 修改授权会废止旧版本，已提交的本地队列必须同步停止。
        if (row.isEnabled()) {
            var pending = calls.findByOwnerIdAndRefAndRevisionAndStatusAndRunIdIsNotNull(
                    owner,ref,row.getRevision(),"ACCEPTED");
            if (!pending.isEmpty()) runs.cancelAll(owner,pending.stream().map(GatewayCallEntity::getRunId).toList());
        }
        row.setEnabled(enable);
        row.setRevision(row.getRevision()+1);
        return publication(publications.save(row));
    }

    private String field(JsonNode body, String name) {
        var value = body.path(name);
        if (!value.isString() || value.asString().isBlank()) throw new IllegalArgumentException();
        return value.asString();
    }

    private CapabilityCandidate target(String ref, String binding) {
        var c = search.resolve(ref);
        if (!"AVAILABLE".equals(c.status()) || "MODEL".equals(c.kind()) || !binding.equals(c.binding()))
            throw new TaskConflict();
        return c;
    }

    private GatewayPublicationEntity grant(long owner, String ref, String binding) {
        return publications.findLockedByOwnerIdAndRef(owner,ref).filter(p -> p.isEnabled()
                && binding.equals(p.getBinding())).orElseThrow(TaskConflict::new);
    }

    private long revision(long owner, String ref, String binding) {
        // 内置工具不需要发布记录，修订号固定为零。
        return BuiltinTool.isDefault(ref) ? 0 : grant(owner, ref, binding).getRevision();
    }

    /** 校验当前实例和真实输入。已发布图沿用原有节点授权。 */
    @Transactional
    public long preflight(String ref, String binding, JsonNode input) {
        var candidate = target(ref,binding);
        validate(candidate,input,"INPUT");
        if ("WORKFLOW".equals(candidate.kind())) return 0;
        if (!Set.of("TOOL","PROVIDER","DEVICE","RESOURCE").contains(candidate.kind())) throw new TaskConflict();
        return revision(owners.currentId(), ref, binding);
    }

    /** 只从持久化运行读取授权和输入。重领、重启或轮询不能换键重发。 */
    public StepOutcome executeApproved(StepAttempt attempt) {
        if (!(SecurityContextHolder.getContext().getAuthentication() instanceof TaskAuthentication identity)
                || !attempt.equals(identity.attempt()) || !identity.active()) throw new TaskConflict();
        var run = history.findByOwnerIdAndId(attempt.ownerId(),attempt.runId()).orElseThrow();
        var snapshot = run.getVersionSnapshot();
        boolean graph = run.getGraphReady()!=null;
        if (graph) snapshot = steps.findByOwnerIdAndId(attempt.ownerId(),attempt.stepId())
                .filter(s -> s.getRunId().equals(run.getId())).orElseThrow().getInput();
        if (!"capability".equals(snapshot.get("kind")) || !attempt.executorRef().equals(snapshot.get("ref")))
            throw new TaskConflict();
        var policy = (Map<?,?>) snapshot.get("policy");
        // 写入必须单独向账户展示实际参数，模型和后台执行身份不能代签。
        boolean manual = !Boolean.FALSE.equals(policy.get("requiresApproval"));
        var key = graph ? (manual ? "plan/" : "reserved/graph/")+run.getId()+"/"+policy.get("operation")
                : manual ? "plan/" + run.getId() + "/" + attempt.stepId() : "reserved/"+attempt.idempotencyKey();
        var receipt = transactions.execute(tx -> {
            var body = JSON.createObjectNode().put("ref",attempt.executorRef()).put("binding",(String)policy.get("binding"));
            body.set("input",JSON.readTree((String)policy.get("input")));
            var current = prepare(key,body);
            if (!current.get("revision").toString().equals(policy.get("publication"))) throw new TaskConflict();
            return current;
        });
        long id = Long.parseLong((String)receipt.get("id"));
        if ("WAITING_USER".equals(receipt.get("status"))) {
            if (manual) {
                receipt = inspect(id,false);
                if ("WAITING_USER".equals(receipt.get("status")))
                    return new StepOutcome(ExecutionState.FAILED,null,null,"APPROVE_"+id);
            }
            if (!identity.active()) throw new TaskConflict();
            if (!manual) receipt = decide(id,JSON.createObjectNode().put("digest",(String)receipt.get("digest")).put("approved",true));
        }
        // 首次回执丢失时先按原键查账，无法核实时停止，不自动重发。
        if (Set.of("UNKNOWN_EFFECT","DISPATCHING").contains(receipt.get("status"))
                || "ACCEPTED".equals(receipt.get("status")) && attempt.attemptNo()>1) receipt = inspect(id,false);
        return switch ((String)receipt.get("status")) {
            case "SUCCEEDED" -> new StepOutcome(ExecutionState.SUCCEEDED,JSON.writeValueAsString(receipt.get("output")),null,null);
            case "ACCEPTED","DISPATCHING" -> new StepOutcome(ExecutionState.FAILED,null,null,"RECEIPT_PENDING");
            case "UNKNOWN_EFFECT" -> new StepOutcome(ExecutionState.FAILED,null,null,"UNKNOWN_EFFECT");
            default -> new StepOutcome(ExecutionState.FAILED,null,null,Objects.toString(receipt.get("reason"),"CAPABILITY_FAILED"));
        };
    }

    /** 同一账户的同一键只能关联一份输入和一个目标。 */
    @Transactional
    public Map<String,Object> prepare(String key, JsonNode body) {
        long owner = owners.currentId();
        if (key.isBlank() || key.length()>128 || !body.has("input")) throw new IllegalArgumentException();
        var ref = field(body,"ref");
        var binding = field(body,"binding");
        var input = body.get("input");
        accounts.findLockedById(owner).orElseThrow();
        var existing = calls.findByOwnerIdAndOperationKey(owner,key);
        if (existing.isPresent()) {
            var old = existing.get();
            if (!ref.equals(old.getRef()) || !binding.equals(old.getBinding())
                    || !input.equals(JSON.readTree(old.getPayload()))) throw new TaskConflict();
            return view(old);
        }
        long revision = revision(owner, ref, binding);
        var candidate = target(ref,binding);
        validate(candidate,input,"INPUT");
        var row = new GatewayCallEntity();
        row.setOwnerId(owner);
        row.setOperationKey(key);
        if (candidate.resourceTarget() != null) {
            var target = candidate.resourceTarget();
            row.setPrincipalId(owner);
            row.setResourceId(Long.valueOf(target.resourceId()));
            row.setCapabilityDefinitionId(Long.valueOf(target.capabilityId()));
            row.setResourceRevision(target.revision());
            row.setTraceId(UUID.randomUUID().toString());
        }
        row.setRef(ref);
        row.setBinding(binding);
        row.setRevision(revision);
        row.setPayload(input.toString());
        row.setDeadline(clock.instant().plusSeconds(600));
        row.setDigest(CapabilityBinding.digest(owner,key,ref,binding,row.getRevision(),input,row.getDeadline()));
        row.setStatus("WAITING_USER");
        return view(calls.save(row));
    }

    /** 仅持锁完成首次确认的请求可投递，进程中断后只能对账。 */
    public Map<String,Object> decide(long id, JsonNode body) {
        long owner = owners.currentId();
        if (!body.path("approved").isBoolean()) throw new IllegalArgumentException();
        var dispatch = transactions.execute(tx -> {
            var row = locked(owner,id);
            if (row.getOperationKey().startsWith("reserved/")
                    && !(SecurityContextHolder.getContext().getAuthentication() instanceof TaskAuthentication))
                throw new TaskConflict();
            if (!field(body,"digest").equals(row.getDigest())) throw new TaskConflict();
            if (!"WAITING_USER".equals(row.getStatus())) return null;
            if (row.getOperationKey().startsWith("plan/") && body.get("approved").asBoolean()) {
                var run = history.findByOwnerIdAndId(owner,Long.valueOf(row.getOperationKey().split("/")[1])).orElseThrow();
                if (run.getState()!=ExecutionState.RUNNING || !clock.instant().isBefore(run.getDeadline())
                        || SecurityContextHolder.getContext().getAuthentication() instanceof TaskAuthentication)
                    throw new TaskConflict();
            }
            row.setDecidedAt(clock.instant());
            if (!row.getDecidedAt().isBefore(row.getDeadline()) || !body.get("approved").asBoolean()) {
                row.setStatus(row.getDecidedAt().isBefore(row.getDeadline()) ? "REJECTED" : "EXPIRED");
                return null;
            }
            var c = target(row.getRef(),row.getBinding());
            if (c.requiresApproval()
                    && !(SecurityContextHolder.getContext().getAuthentication() instanceof
                    org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken))
                throw new TaskConflict();
            var input = JSON.readTree(row.getPayload());
            validate(c,input,"INPUT");
            // 显式发布的能力需复核授权修订，默认工具仍须通过上面的账户、指纹和输入校验。
            if (!"DEFAULT".equals(c.publication())) {
                var grant = grant(owner,row.getRef(),row.getBinding());
                if (grant.getRevision()!=row.getRevision()) throw new TaskConflict();
            }
            row.setDeadline(clock.instant().plusSeconds(c.policy().timeoutSeconds()));
            // 本地持久任务的回执与运行同事务落库。
            switch (c.kind()) {
                case "AGENT","WORKFLOW" -> {
                    // 这里只处理经网关确认的后台运行。即时助手由 AgentTools 在原会话内完成。
                    row.setRunId(startBackgroundRun(row,c,input));
                    row.setStatus("ACCEPTED");
                    return null;
                }
                case "TOOL","PROVIDER","DEVICE","RESOURCE","LOCAL_ACP" -> {
                    row.setStatus("DISPATCHING");
                    return row;
                }
                default -> throw new TaskConflict();
            }
        });
        if (dispatch == null) return view(calls.findByOwnerIdAndId(owner,id).orElseThrow());
        return exchange(dispatch,true,false);
    }

    private long startBackgroundRun(GatewayCallEntity row, CapabilityCandidate c, JsonNode input) {
        var parts = c.ref().split("[:@]");
        long id = Long.parseLong(parts[1]);
        var key = operation(row).operationKey();
        if (c.kind().equals("WORKFLOW")) {
            var kind = "workflows";
            var revision = (Integer) plans.get(kind,id,null).get("published");
            if (!parts[2].equals(plans.get(kind,id,revision).get("id"))) throw new TaskConflict();
            long run = plans.invoke(kind,id,key,JSON.convertValue(input,Map.class));
            if (tasks.status(run).planVersion()!=revision) throw new TaskConflict();
            return run;
        }
        long task = tasks.create(id,"能力调用 "+c.ref(),null);
        var policy = records.findByOwnerIdAndId(row.getOwnerId(),task).orElseThrow().getPolicySnapshot();
        policy.put("gatewayCall",row.getId().toString());
        policy.put("textOnly", true);
        return tasks.start(task,key,input.asString());
    }

    private GatewayCallEntity locked(long owner,long id) {
        return calls.findLockedByOwnerIdAndId(owner,id).orElseThrow();
    }

    private ProviderCall operation(GatewayCallEntity row) {
        return new ProviderCall(row.getOwnerId(),row.getRef(),"gateway-"+row.getId(),row.getDeadline());
    }

    private boolean active(GatewayCallEntity row) {
        return publications.findByOwnerIdAndRef(row.getOwnerId(),row.getRef())
                .filter(p -> p.isEnabled() && p.getRevision()==row.getRevision()).isPresent();
    }

    /** 查询不能发起新调用。未收到确认回包的操作不自动标为失败。 */
    public Map<String,Object> inspect(long id, boolean cancel) {
        long owner = owners.currentId();
        var row = transactions.execute(tx -> {
            var current = locked(owner,id);
            boolean expired = !clock.instant().isBefore(current.getDeadline());
            if ("WAITING_USER".equals(current.getStatus()) && (cancel || expired))
                current.setStatus(expired ? "EXPIRED" : "CANCELLED");
            if ("DISPATCHING".equals(current.getStatus()) && expired) unknown(current);
            if (cancel && current.getResourceId() != null && "DISPATCHING".equals(current.getStatus()))
                current.setReason("CANCEL_REQUESTED");
            if (current.getRunId()!=null && "ACCEPTED".equals(current.getStatus())) {
                if (cancel) runs.cancel(owner,current.getRunId());
                var run = tasks.status(current.getRunId());
                switch (run.state()) {
                    case SUCCEEDED -> {
                        current.setStatus("SUCCEEDED");
                        current.setResult(JSON.writeValueAsString(current.getRef().startsWith("agent-connector:")
                                ? run.text() : Map.of("text", Objects.toString(run.text(),""))));
                    }
                    case FAILED -> {
                        // 设备丢失回执时，运行失败不代表外部操作没有发生。
                        if (tasks.steps(current.getRunId()).stream().anyMatch(s -> "UNKNOWN_EFFECT".equals(s.reason())))
                            unknown(current);
                        else {
                            current.setStatus("FAILED");
                            current.setReason("RUN_FAILED");
                        }
                    }
                    case CANCELLED -> current.setStatus("CANCELLED");
                    default -> { }
                }
            }
            return current;
        });
        if (row.getRunId()==null && pending(row) && !"DISPATCHING".equals(row.getStatus()))
            return exchange(row,false,cancel);
        return view(row);
    }

    private boolean pending(GatewayCallEntity row) {
        return Set.of("ACCEPTED","DISPATCHING","UNKNOWN_EFFECT").contains(row.getStatus());
    }

    private void unknown(GatewayCallEntity row) {
        if (row.getResourceId() != null && row.getErrorCode() == null) {
            row.setErrorCode("UNKNOWN_EFFECT");
            row.setDurationMs(Math.max(0, java.time.Duration.between(row.getDecidedAt(), clock.instant()).toMillis()));
        }
        row.setStatus("UNKNOWN_EFFECT");
        row.setReason("RECONCILIATION_REQUIRED");
    }

    private Map<String,Object> exchange(GatewayCallEntity row, boolean start, boolean cancel) {
        CapabilityCandidate candidate;
        try {
            candidate = target(row.getRef(),row.getBinding());
            if (start && !clock.instant().isBefore(row.getDeadline())) throw new TaskConflict();
            if (!"DEFAULT".equals(candidate.publication()) && !active(row)) throw new TaskConflict();
        } catch (NoSuchElementException | TaskConflict unavailable) {
            if (!start) return view(row);
            return store(row,new ProviderReceipt("UNAVAILABLE",null,null));
        }
        if (!start && !(cancel ? candidate.policy().cancellable() : candidate.policy().queryable())) {
            if (cancel) throw new TaskConflict();
            return view(row);
        }
        if (candidate.resourceTarget() != null) return dispatchResource(row, candidate);
        ProviderReceipt receipt;
        try {
            var input = JSON.readTree(row.getPayload());
            receipt = switch (candidate.kind()) {
                case "TOOL" -> ProviderReceipt.success(BuiltinTool.catalog().get(candidate.name()).invoke(input));
                case "LOCAL_ACP" -> invokeAcp(row, candidate, input.asString());
                case "DEVICE" -> devices.invokeBound(row.getOwnerId(),candidate,input,() -> active(row));
                case "PROVIDER" -> {
                    var source = providers.stream().filter(p -> p.visibleTo(row.getOwnerId())
                            && p.descriptor().providerRef().equals(row.getRef()) && p.authorized(row.getOwnerId()))
                            .findFirst().orElseThrow();
                    yield contact(source,row,input,start,cancel,candidate.policy().timeoutSeconds());
                }
                default -> throw new TaskConflict();
            };
            if ("SUCCEEDED".equals(receipt.status())) validate(candidate,receipt.output(),"OUTPUT");
            if ("ACCEPTED".equals(receipt.status()) && (!candidate.policy().queryable()
                    || receipt.operationId()==null || receipt.operationId().isBlank())) throw new IllegalStateException();
        } catch (RuntimeException failure) {
            // 不向客户端复制异常或凭据，不以传输失败推断副作用未发生。
            receipt = "TOOL".equals(candidate.kind())
                    ? new ProviderReceipt(failure instanceof IllegalArgumentException ? "INVALID_INPUT" : "FAILED",null,null)
                    : null;
        }
        return store(row,receipt);
    }

    // 会话审批后在原调用内等待 ACP 终态。绑定会话后复核指纹，断线或丢失结果时禁止重发。
    private ProviderReceipt invokeAcp(GatewayCallEntity row, CapabilityCandidate candidate, String text) {
        var agent = deviceService.bind(row.getOwnerId(), Long.parseLong(candidate.deviceId()), candidate.toolId());
        target(row.getRef(), row.getBinding());
        if (!active(row)) throw new TaskConflict();
        var key = operation(row).operationKey();
        var context = new cc.guyimaple.project.babata.common.domain.RunContext(row.getOwnerId(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), row.getBinding(), key, row.getDeadline(), key);
        var handle = agent.start(new cc.guyimaple.project.babata.common.domain.AgentInput(key, text), context);
        var last = reactor.adapter.JdkFlowAdapter.flowPublisherToFlux(handle.events()).blockLast();
        if (last == null || !"run.completed".equals(last.type())) throw new TaskConflict();
        return ProviderReceipt.success(JSON.valueToTree(last.payload()));
    }

    private ProviderReceipt contact(CapabilityProvider source, GatewayCallEntity row, JsonNode input,
                                    boolean start, boolean cancel, int timeout) {
        var call = operation(row);
        // 提供方仅接收显式账户上下文。等待超时后中断本地线程，仍按未知副作用处理。
        var request = new java.util.concurrent.FutureTask<ProviderReceipt>(() -> {
            if (!active(row) || !source.authorized(call.owner()) || !source.visibleTo(call.owner()))
                return new ProviderReceipt("UNAVAILABLE",null,null);
            return start ? source.start(call,input) : cancel ? source.cancel(call,row.getExternalId())
                    : source.query(call,row.getExternalId());
        });
        Thread.startVirtualThread(request);
        try {
            return request.get(timeout,java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return null;
        } catch (java.util.concurrent.TimeoutException | java.util.concurrent.ExecutionException lost) {
            return null;
        } finally {
            request.cancel(true);
        }
    }

    private boolean resourceActive(GatewayCallEntity row) {
        if (calls.findByOwnerIdAndIdAndStatusAndReasonIsNull(row.getOwnerId(), row.getId(), "DISPATCHING").isEmpty())
            throw new cc.guyimaple.project.babata.capability.exception.resource.ResourceFailure("CANCELLED");
        return active(row) && clock.instant().isBefore(row.getDeadline());
    }

    private Map<String,Object> dispatchResource(GatewayCallEntity row, CapabilityCandidate candidate) {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        try {
            // 发送发生在独立线程中，显式携带已冻结的授权与租约检查，禁止再次解析新目标。
            var output = resources.dispatch(row.getOwnerId(), row.getResourceId(), row.getResourceRevision(),
                    row.getCapabilityDefinitionId(), JSON.readTree(row.getPayload()),
                    () -> resourceActive(row)
                            && (!(auth instanceof TaskAuthentication task) || task.active())
                            && (!(auth instanceof org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken jwt)
                            || jwt.getToken().getExpiresAt() != null && clock.instant().isBefore(jwt.getToken().getExpiresAt())));
            validate(candidate, output, "OUTPUT");
            return store(row, ProviderReceipt.success(output));
        } catch (RuntimeException failure) {
            String code = failure instanceof cc.guyimaple.project.babata.capability.exception.resource.ResourceFailure error
                    ? error.getMessage() : "UNAVAILABLE";
            boolean uncertain = !"READ_ONLY".equals(candidate.policy().effect())
                    && !Set.of("BUSY","ACCESS_DENIED","INVALID_INPUT","RESOURCE_DISABLED","DRIVER_UNAVAILABLE",
                    "UNKNOWN_OPERATION","UNSUPPORTED_ACCESS_MODE").contains(code);
            String status = "CANCELLED".equals(code) ? "CANCELLED" : "FAILED";
            return store(row, uncertain ? null : new ProviderReceipt(status, null, null), code);
        }
    }

    private Map<String,Object> store(GatewayCallEntity row, ProviderReceipt receipt) {
        return store(row, receipt, null);
    }

    private Map<String,Object> store(GatewayCallEntity row, ProviderReceipt receipt, String error) {
        return transactions.execute(tx -> {
            var current = locked(row.getOwnerId(),row.getId());
            if (!pending(current)) return view(current);
            if (current.getResourceId() != null) {
                current.setDurationMs(Math.max(0, java.time.Duration.between(current.getDecidedAt(), clock.instant()).toMillis()));
                current.setErrorCode(error != null ? error : receipt == null ? "UNKNOWN_EFFECT"
                        : "SUCCEEDED".equals(receipt.status()) ? null : receipt.status());
            }
            if (receipt==null || receipt.status()==null || current.getExternalId()!=null && receipt.operationId()!=null
                    && !current.getExternalId().equals(receipt.operationId())) {
                unknown(current);
                return view(current);
            }
            if (receipt.operationId()!=null) current.setExternalId(receipt.operationId());
            current.setReason(null);
            switch (receipt.status()) {
                case "SUCCEEDED" -> {
                    current.setStatus("SUCCEEDED");
                    current.setResult(receipt.output().toString());
                }
                case "ACCEPTED","CANCELLED" -> current.setStatus(receipt.status());
                case "BUSY","UNAVAILABLE","INVALID_INPUT","FAILED" -> {
                    current.setStatus("FAILED");
                    current.setReason(receipt.status());
                }
                default -> unknown(current);
            }
            return view(current);
        });
    }

    private Map<String,Object> view(GatewayCallEntity row) {
        var result = new LinkedHashMap<String,Object>();
        result.put("id",row.getId().toString());
        if (row.getResourceId() != null) {
            result.put("resourceId", row.getResourceId().toString());
            result.put("resourceRevision", row.getResourceRevision());
            result.put("traceId", row.getTraceId());
            result.put("errorCode", row.getErrorCode());
            result.put("durationMs", row.getDurationMs());
        }
        result.put("ref",row.getRef());
        result.put("binding",row.getBinding());
        result.put("revision",row.getRevision());
        result.put("input",JSON.readTree(row.getPayload()));
        result.put("digest",row.getDigest());
        result.put("deadline",row.getDeadline().toString());
        result.put("status",row.getStatus());
        result.put("reason",row.getReason());
        result.put("externalId",row.getExternalId());
        result.put("runId",Objects.toString(row.getRunId(),null));
        result.put("output",row.getResult()==null ? null : JSON.readTree(row.getResult()));
        result.put("usage",Map.of("calls",row.getDecidedAt()==null || Set.of("REJECTED","EXPIRED").contains(row.getStatus()) ? 0 : 1,
                "cost","UNKNOWN"));
        result.put("retryable","BUSY".equals(row.getReason()));
        return result;
    }
}
