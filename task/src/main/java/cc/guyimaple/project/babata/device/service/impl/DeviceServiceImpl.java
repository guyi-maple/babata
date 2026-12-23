package cc.guyimaple.project.babata.device.service.impl;

import cc.guyimaple.project.babata.device.domain.entity.*;
import cc.guyimaple.project.babata.device.domain.repository.*;
import cc.guyimaple.project.babata.device.service.DeviceService;
import cc.guyimaple.project.babata.security.domain.entity.PermissionGrantEntity;
import cc.guyimaple.project.babata.security.domain.repository.PermissionGrantRepository;
import cc.guyimaple.project.babata.domain.task.TaskConflict;
import cc.guyimaple.project.babata.security.service.OwnerContext;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.security.*;
import java.time.*;
import java.util.*;

/** 配对、授权、轮换与设备会话隔离。凭据只在签发时返回明文。 */
@Service
@Transactional
@RequiredArgsConstructor
public class DeviceServiceImpl implements DeviceService {
    private static final SecureRandom RANDOM = new SecureRandom();
    private final OwnerContext owners;
    private final DeviceRepository devices;
    private final PairTicketRepository tickets;
    private final DeviceCapabilityRepository capabilities;
    private final PermissionGrantRepository grants;
    private final CommandGateway gateway;
    private final Clock clock;
    @Value("${babata.devices.heartbeat:15}") private int heartbeat;
    @Value("${babata.devices.offline:45}") private int offline;

    private static String token() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String digest(String raw) {
        if (raw == null || !raw.matches("[A-Za-z0-9_-]{43}")) throw new IllegalArgumentException();
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(raw.getBytes(java.nio.charset.StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }

    /** 将五分钟有效的单次票据摘要绑定到当前账户。 */
    public Map<String, Object> ticket() {
        var row = new PairTicketEntity();
        var secret = token();
        row.setOwnerId(owners.currentId());
        row.setDigest(digest(secret));
        row.setExpiresAt(clock.instant().plusSeconds(300));
        tickets.save(row);
        return Map.of("ticket", secret, "expiresAt", row.getExpiresAt());
    }

    /** 加锁兑换票据，新设备默认未获任何授权。 */
    public Map<String, Object> link(String ticket, String name) {
        if (name == null || name.isBlank() || name.length() > 80 || name.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException();
        var row = tickets.findLockedByDigest(digest(ticket)).orElseThrow();
        if (row.isUsed() || !clock.instant().isBefore(row.getExpiresAt())) throw new TaskConflict();
        row.setUsed(true);
        var device = new DeviceEntity();
        device.setOwnerId(row.getOwnerId());
        device.setName(name.strip());
        var credentials = rotate(device);
        var cap = new DeviceCapabilityEntity();
        cap.setOwnerId(row.getOwnerId());
        cap.setDeviceId(device.getId());
        capabilities.save(cap);
        return credentials;
    }

    /** 轮换会使旧会话立刻失效。 */
    public Map<String, Object> refresh(String secret) {
        return rotate(devices.findLockedByRefreshHash(digest(secret)).orElseThrow());
    }

    private Map<String, Object> rotate(DeviceEntity d) {
        if (d.isRevoked()) throw new TaskConflict();
        String access = token(), refresh = token();
        d.setAccessHash(digest(access));
        d.setRefreshHash(digest(refresh));
        d.setSessionId(null);
        d.setExpiresAt(clock.instant().plusSeconds(900));
        devices.save(d);
        return Map.of("deviceId", d.getId().toString(), "access", access, "refresh", refresh,
                "expiresAt", d.getExpiresAt());
    }

    private boolean online(DeviceEntity d) {
        return d.getSessionId() != null && d.getLastSeen().plusSeconds(offline).isAfter(clock.instant())
                && d.getExpiresAt().isAfter(clock.instant()) && !d.isRevoked();
    }

    /** 批量加载能力与授权，避免按设备逐条查询。 */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> list() {
        var owner = owners.currentId();
        var caps = new HashMap<Long, DeviceCapabilityEntity>();
        capabilities.findByOwnerId(owner).forEach(c -> caps.put(c.getDeviceId(), c));
        var valid = new HashSet<Long>();
        grants.findByOwnerId(owner).stream().filter(g -> (gateway.valid(g, g.getResourceId()) || gateway.valid(g, g.getResourceId(), CommandGateway.AUDIO)))
                .forEach(g -> valid.add(g.getId()));
        return devices.findByOwnerIdOrderById(owner).stream().map(d -> {
            var cap = caps.get(d.getId());
            return Map.<String, Object>of("id", d.getId().toString(), "name", d.getName(),
                    "state", d.isRevoked() ? "REVOKED" : online(d) ? "ONLINE" : "OFFLINE",
                    "tag", d.getTag(), "lastSeen", Objects.toString(d.getLastSeen(), ""), "declared", cap.isDeclared(),
                    "allowed", valid.contains(cap.getGrantId()), "scope", cap.getScope());
        }).toList();
    }

    /** 用户显式授予对应设备能力，撤销时同时清除凭据和会话。 */
    public void change(long id, boolean revoke) {
        change(id, revoke, CommandGateway.SCOPE);
    }

    /** 按页面确认的能力校验，防止设备切换声明后误授权。 */
    public void change(long id, boolean revoke, String scope) {
        var owner = owners.currentId();
        var d = devices.findLockedByOwnerIdAndId(owner, id).orElseThrow();
        var cap = capabilities.findByOwnerIdAndDeviceId(owner, id).orElseThrow();
        if (d.isRevoked()) throw new TaskConflict();
        var old = Optional.ofNullable(cap.getGrantId()).flatMap(g -> grants.findLockedByOwnerIdAndId(owner, g));
        if (revoke) {
            old.ifPresent(g -> g.setRevokedAt(clock.instant()));
            d.setRevoked(true);
            d.setRefreshHash(null);
            d.setAccessHash(null);
            d.setSessionId(null);
            return;
        }
        if (!cap.isDeclared() || !cap.getScope().equals(scope) || old.filter(g -> gateway.valid(g, id, scope)).isPresent()) throw new TaskConflict();
        var g = new PermissionGrantEntity();
        g.setOwnerId(owner);
        g.setResourceId(id);
        boolean audio = CommandGateway.AUDIO.equals(scope);
        g.setOrigin(audio ? CommandGateway.LOCAL : CommandGateway.ORIGIN);
        g.setScope(scope);
        g.setDataScope(audio ? "private" : "synthetic");
        g.setExpiresAt(clock.instant().plus(Duration.ofDays(30)));
        g.setMaxCalls(1000);
        cap.setGrantId(grants.save(g).getId());
    }

    private void check(DeviceEntity d, String session) {
        if (!online(d) || !session.equals(d.getSessionId())) throw new TaskConflict();
    }

    /** 首帧校验独立访问凭据，之后的每一帧校验设备与连接代次。 */
    public Map<String, Object> receive(String session, long id, String type, Map<String, Object> data) {
        var d = devices.findLockedById(id).orElseThrow();
        if ("HELLO".equals(type)) {
            if (d.isRevoked() || !clock.instant().isBefore(d.getExpiresAt())
                    || !digest((String) data.get("access")).equals(d.getAccessHash())) throw new TaskConflict();
            d.setSessionId(session);
            d.setAccessHash(null);
        } else check(d, session);
        d.setLastSeen(clock.instant());
        if (type.equals("HELLO") || type.equals("CAPABILITIES_UPDATED")) {
            var cap = capabilities.findByOwnerIdAndDeviceId(d.getOwnerId(), id).orElseThrow();
            String tag = Objects.toString(data.get("tag"),d.getTag());
            if (!tag.matches("[a-zA-Z0-9_-]{1,32}")) throw new IllegalArgumentException();
            d.setTag(tag);
            String scope = List.of(CommandGateway.AUDIO).equals(data.get("capabilities")) ? CommandGateway.AUDIO : CommandGateway.SCOPE;
            if (cap.getGrantId() != null && !scope.equals(cap.getScope())) throw new TaskConflict();
            cap.setScope(scope);
            cap.setDeclared(List.of(scope).equals(data.get("capabilities")));
            return Map.of("type", type.equals("HELLO") ? "WELCOME" : "EVENT_ACK",
                    "heartbeat", heartbeat, "offline", offline);
        }
        if ("PING".equals(type)) return Map.of("type", "PONG");
        return gateway.receive(d, data, type);
    }

    /** 每次下发先重查设备是否仍然在线和被授权。 */
    public Map<String, Object> poll(String session, long id) {
        var d = devices.findLockedById(id).orElseThrow();
        check(d, session);
        return gateway.next(d);
    }

    /** 旧连接关闭时不得清除已重连的会话。 */
    public void disconnect(String session, long id) {
        devices.findLockedById(id).filter(d -> session.equals(d.getSessionId())).ifPresent(d -> d.setSessionId(null));
    }

    /** 将离线设备的超期命令交回任务状态机。 */
    public void expire() { gateway.expire(); }
}
