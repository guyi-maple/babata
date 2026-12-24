package cc.guyimaple.project.babata.device.service.impl;

import cc.guyimaple.project.babata.security.auth.TaskAuthentication;
import cc.guyimaple.project.babata.common.domain.AcpTool;
import cc.guyimaple.project.babata.common.domain.AgentConnector;
import cc.guyimaple.project.babata.common.domain.AgentInput;
import cc.guyimaple.project.babata.common.domain.RunContext;
import cc.guyimaple.project.babata.common.domain.RunEvent;
import cc.guyimaple.project.babata.common.domain.RunHandle;
import cc.guyimaple.project.babata.common.domain.RunIdentificationRef;
import cc.guyimaple.project.babata.device.domain.entity.DeviceEntity;
import cc.guyimaple.project.babata.common.exception.TaskConflict;
import cc.guyimaple.project.babata.device.domain.repository.DeviceCapabilityRepository;
import cc.guyimaple.project.babata.device.domain.repository.DeviceRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;

/** 将本地 Agent 运行绑定到已认证设备会话，断线后不重投可能产生副作用的请求。 */
@Component
@RequiredArgsConstructor
public class AcpGateway {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final DeviceRepository devices;
    private final DeviceCapabilityRepository capabilities;
    private final Clock clock;
    private final Map<Long, AcpPending> active = new ConcurrentHashMap<>();
    private final DeviceAccess access;

    /** 只允许发起账户取消自己的运行。 */
    public boolean cancel(RunIdentificationRef run) {
        for (var call : active.values()) {
            if (call.identification().equals(run)) {
                call.cancel();
                return true;
            }
        }
        return false;
    }

    static boolean supports(String scope) {
        return scope.matches("acp[.][a-z][a-z0-9_-]{0,47}@1");
    }

    /** 批量匹配在线设备，仅接收保留命名空间下的第一版工具。 */
    public List<AcpTool> tools(long owner) {
        var instances = access.instances(owner);
        var online = devices.findByOwnerIdOrderById(owner).stream().filter(access::online)
                .filter(d -> instances.containsKey(d.getId()) && instances.get(d.getId()).isEnabled())
                .collect(Collectors.toMap(DeviceEntity::getId, d -> d));
        if (online.isEmpty()) return List.of();
        return capabilities.findByOwnerId(owner).stream()
                .filter(c -> c.isDeclared() && online.containsKey(c.getDeviceId())
                        && supports(c.getScope()))
                .map(c -> new AcpTool(c.getDeviceId(), online.get(c.getDeviceId()).getName(),
                        c.getScope().substring(4, c.getScope().length() - 2),
                        online.get(c.getDeviceId()).getAcpModels().getOrDefault(c.getScope(), List.of()))).toList();
    }

    /** 固定账户、连接代次与调用方授权期限，禁止跨设备切换。 */
    public AgentConnector bind(long owner, long deviceId, String toolId) {
        var device = devices.findByOwnerIdAndId(owner, deviceId).filter(access::online).orElseThrow();
        var auth = SecurityContextHolder.getContext().getAuthentication();
        BooleanSupplier valid;
        if (auth instanceof TaskAuthentication task) valid = task::active;
        else if (auth instanceof JwtAuthenticationToken jwt && jwt.isAuthenticated())
            valid = () -> jwt.getToken().getExpiresAt() != null && clock.instant().isBefore(jwt.getToken().getExpiresAt());
        else throw new NoSuchElementException();
        var instance = access.enabled(owner, deviceId).orElseThrow();
        var binding = new DeviceBinding(owner, deviceId, instance.getVersion(), device.getSessionId(), "acp." + toolId + "@1", null, valid);
        if (!supports(binding.scope()) || !allowed(binding)) throw new NoSuchElementException();
        return new AgentConnector() {
            /** 每台设备串行执行本地 Agent，超时后不自动重发。 */
            public RunHandle start(AgentInput input, RunContext context) {
                if (context.ownerId() != owner || !valid.getAsBoolean() || !allowed(binding)) throw new TaskConflict();
                // 拒绝过期选项，不能静默改用设备默认模型。
                if (input.acpModelId() != null && !device.getAcpModels().getOrDefault(binding.scope(), List.of())
                        .contains(input.acpModelId())) throw new TaskConflict();
                var call = new AcpPending(active, binding, context, input);
                long millis = Duration.between(clock.instant(), context.deadline()).toMillis();
                if (millis <= 0 || JSON.writeValueAsBytes(input).length > 60000) throw new TaskConflict();
                synchronized (call) {
                    // 先占用执行槽再发布首个事件，防止快速回包越过运行开始事件。
                    if (active.putIfAbsent(deviceId, call) != null) throw new TaskConflict();
                    call.events.tryEmitNext(new RunEvent(context.runId(), ++call.emitted, "run.started", "", null));
                    call.expiry = reactor.core.scheduler.Schedulers.parallel().schedule(
                            () -> expire(call), millis, TimeUnit.MILLISECONDS);
                }
                return call;
            }
            /** 只取消当前绑定启动的请求。 */
            public void cancel(RunHandle run) {
                if (run instanceof AcpPending call && call.binding == binding) call.cancel();
            }
        };
    }

    private boolean allowed(DeviceBinding b) {
        return access.current(b) && capabilities.findByOwnerIdAndDeviceIdAndScope(b.owner(), b.device(), b.scope())
                .filter(c -> c.isDeclared()).isPresent();
    }

    private void expire(AcpPending call) {
        synchronized (call) {
            call.finish("run.failed", call.sent ? "UNKNOWN_EFFECT" : "AGENT_UNAVAILABLE");
        }
    }

    void disconnect(long device, String session) {
        var call = active.get(device);
        if (call != null && call.binding.session().equals(session)) expire(call);
    }

    Map<String,Object> poll(DeviceEntity d) {
        var call = active.get(d.getId());
        if (call == null) return Map.of();
        synchronized (call) {
            var b = call.binding;
            if (b.owner() != d.getOwnerId() || !b.session().equals(d.getSessionId())) {
                expire(call);
                return Map.of();
            }
            // 到达网关投递点后再次校验工具声明与授权，已投递的请求只允许发送取消。
            if (!b.active().getAsBoolean() || !allowed(b)) call.cancel();
            if (call.done || !clock.instant().isBefore(call.context.deadline())) return Map.of();
            if (call.cancelled && !call.cancelSent) {
                call.cancelSent = true;
                return Map.of("type","ACP_CANCEL","callId",call.id());
            }
            if (call.sent) return Map.of();
            call.sent = true;
            return Map.of("type","ACP_CALL","callId",call.id(),"capability",b.scope(),
                    "deadline",call.context.deadline().toString(),"input",call.input);
        }
    }

    void receive(DeviceEntity device, Map<String,Object> data) {
        var call = active.get(device.getId());
        if (call == null || !call.id().equals(data.get("callId"))) return;
        synchronized (call) {
            if (!call.sent || call.done || !call.binding.session().equals(device.getSessionId())
                    || call.binding.owner() != device.getOwnerId()) return;
            long seq = ((Number) data.get("sequence")).longValue();
            if (seq <= call.sequence) return;
            if (seq != call.sequence + 1) {
                expire(call);
                return;
            }
            call.sequence = seq;
            if (!allowed(call.binding) || !call.binding.active().getAsBoolean()) call.cancel();
            String type = (String) data.get("event");
            if ("cancelled".equals(type)) call.finish("run.cancelled", "");
            else if (call.cancelled) {
                if (!"delta".equals(type)) expire(call);
            } else if ("delta".equals(type)) {
                String text = (String) data.get("text");
                if (text == null || text.isEmpty() || call.output.length() + text.length() > 32000) call.cancel();
                else {
                    call.output.append(text);
                    call.events.tryEmitNext(new RunEvent(call.context.runId(), ++call.emitted, "message.delta", text, null));
                }
            } else if ("completed".equals(type) && !call.output.isEmpty())
                call.finish("run.completed", call.output.toString());
            else call.finish("run.failed", "ACP_FAILED");
        }
    }

}
