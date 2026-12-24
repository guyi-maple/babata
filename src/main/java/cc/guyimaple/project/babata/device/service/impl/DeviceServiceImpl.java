package cc.guyimaple.project.babata.device.service.impl;

import cc.guyimaple.project.babata.device.config.DeviceProperties;
import cc.guyimaple.project.babata.common.domain.AcpTool;
import cc.guyimaple.project.babata.common.domain.AgentConnector;
import cc.guyimaple.project.babata.common.domain.RunIdentificationRef;
import cc.guyimaple.project.babata.device.domain.entity.DeviceCapabilityEntity;
import cc.guyimaple.project.babata.device.domain.entity.DeviceConnectorEntity;
import cc.guyimaple.project.babata.device.domain.entity.DeviceEntity;
import cc.guyimaple.project.babata.device.domain.entity.PairTicketEntity;
import cc.guyimaple.project.babata.common.exception.TaskConflict;
import cc.guyimaple.project.babata.device.domain.repository.DeviceCapabilityRepository;
import cc.guyimaple.project.babata.device.domain.repository.DeviceConnectorRepository;
import cc.guyimaple.project.babata.device.domain.repository.DeviceRepository;
import cc.guyimaple.project.babata.device.domain.repository.PairTicketRepository;
import cc.guyimaple.project.babata.device.service.DeviceService;
import cc.guyimaple.project.babata.security.service.OwnerContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.security.*;
import java.time.*;
import java.util.*;

/** 配对、轮换与设备会话隔离。凭据只在签发时返回明文。 */
@Service
@Transactional
@RequiredArgsConstructor
public class DeviceServiceImpl implements DeviceService {
    private static final SecureRandom RANDOM = new SecureRandom();
    private final OwnerContext owners;
    private final DeviceRepository devices;
    private final PairTicketRepository tickets;
    private final DeviceCapabilityRepository capabilities;
    private final DeviceTools tools;
    private final AcpGateway acp;
    private final DeviceConnectorRepository connectors;
    private final DeviceAccess access;
    private final Clock clock;
    private final DeviceProperties settings;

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

    /** 加锁兑换票据，设备连接后上报能力。 */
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
        // 共用配对主键，身份与实例在同一事务创建，待账户明确启用。
        var connector = new DeviceConnectorEntity();
        connector.setOwnerId(device.getOwnerId());
        connector.setDeviceId(device.getId());
        connector.setId(device.getId());
        connectors.save(connector);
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

    /** 在投递使用的设备锁内切换授权，撤销后只能重新配对。 */
    public void enable(long id, boolean enabled) {
        var owner = owners.currentId();
        var device = devices.findLockedByOwnerIdAndId(owner, id).orElseThrow();
        if (device.isRevoked()) throw new TaskConflict();
        connectors.findByOwnerIdAndDeviceId(owner, id).orElseThrow().setEnabled(enabled);
    }

    /** 在账户范围内筛选指定设备的本地工具。 */
    public List<String> acpTools(long id) {
        return tools(owners.currentId()).stream().filter(t -> t.deviceId() == id)
                .map(AcpTool::toolId).sorted().toList();
    }

    /** 交由设备网关批量解析可用工具。 */
    public List<AcpTool> tools(long owner) {
        return acp.tools(owner);
    }

    /** 绑定启用的实例版本、工具和连接代次。 */
    public AgentConnector bind(long owner, long deviceId, String toolId) {
        return acp.bind(owner, deviceId, toolId);
    }

    /** 将取消请求路由至原账户的运行。 */
    public boolean cancel(RunIdentificationRef run) {
        return acp.cancel(run);
    }

    /** 批量加载设备能力，避免按设备逐条查询。 */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> list() {
        var owner = owners.currentId();
        var instances = access.instances(owner);
        var caps = capabilities.findByOwnerId(owner).stream().filter(c -> c.isDeclared())
                .sorted(Comparator.comparing(DeviceCapabilityEntity::getScope))
                .collect(java.util.stream.Collectors.groupingBy(DeviceCapabilityEntity::getDeviceId));
        return devices.findByOwnerIdOrderById(owner).stream().map(d -> {
            var declared = caps.getOrDefault(d.getId(), List.of());
            boolean online = access.online(d);
            var entries = declared.stream()
                    .map(c -> Map.of("scope", c.getScope())).toList();
            Map<String, Object> view = new HashMap<>(Map.<String, Object>of("id", d.getId().toString(), "name", d.getName(),
                    "state", d.isRevoked() ? "REVOKED" : online ? "ONLINE" : "OFFLINE",
                    "tag", d.getTag(), "lastSeen", Objects.toString(d.getLastSeen(), ""), "capabilities", entries));
            var instance = instances.get(d.getId());
            boolean enabled = instance != null && instance.isEnabled() && !d.isRevoked();
            view.put("implementation", "device-hub");
            view.put("enabled", enabled);
            view.put("available", enabled && online);
            view.put("acpAvailable", enabled && online && declared.stream().anyMatch(c -> AcpGateway.supports(c.getScope())));
            view.put("version", instance == null ? null : instance.getVersion());
            view.put("deviceId", d.getId().toString());
            if (d.getAllowedSites() != null) {
                view.put("allowedSites", d.getAllowedSites());
                view.put("sitesLocked", d.isSitesLocked());
                view.put("siteError", d.isSiteError());
                if (d.getPendingSites() != null) view.put("pendingSites", d.getPendingSites());
            }
            return view;
        }).toList();
    }

    /** 在设备锁内替换待同步快照，离线期间保留最后一次编辑。 */
    @Override
    public void updateSites(long id, List<String> sites) {
        var d = devices.findLockedByOwnerIdAndId(owners.currentId(), id).orElseThrow();
        if (d.isRevoked() || d.isSitesLocked() || d.getAllowedSites() == null
                || access.enabled(d.getOwnerId(), id).isEmpty()) throw new TaskConflict();
        d.setPendingSites(siteList(sites));
        d.setSiteUpdateId(UUID.randomUUID().toString());
        d.setSiteSentAt(null);
        d.setSiteError(false);
    }

    private List<String> siteList(Object raw) {
        if (!(raw instanceof List<?> list) || list.size() > 32) throw new IllegalArgumentException();
        var rules = new LinkedHashSet<String>();
        for (var item : list) {
            if (!(item instanceof String rule) || rule.isBlank() || rule.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 256
                    || !rule.equals(rule.strip()) || rule.chars().anyMatch(Character::isISOControl)
                    || !rules.add(rule)) throw new IllegalArgumentException();
            // 正则只匹配站点源。普通地址保留字面含义，域名中的点不会变成通配符。
            if (rule.startsWith("re:") || rule.startsWith("^")) {
                var pattern = rule.startsWith("re:") ? rule.substring(3) : rule;
                if (pattern.isBlank()) throw new IllegalArgumentException();
                java.util.regex.Pattern.compile(pattern);
            } else {
                var uri = java.net.URI.create(rule);
                if (!rule.matches("https?://[^/?#]+/?") || uri.getHost() == null
                        || uri.getUserInfo() != null || uri.getPort() > 65535) throw new IllegalArgumentException();
            }
        }
        return List.copyOf(rules);
    }

    private void finishSites(DeviceEntity d, boolean failed) {
        d.setPendingSites(null);
        d.setSiteUpdateId(null);
        d.setSiteSentAt(null);
        d.setSiteError(failed);
    }

    private void reportSites(DeviceEntity d, Map<String, Object> data) {
        // 旧客户端和手机不参与配置同步，不得收到未知指令。
        if (!data.containsKey("allowedSites") && !data.containsKey("sitesLocked")) {
            d.setAllowedSites(null);
            d.setSitesLocked(false);
            return;
        }
        if (!(data.get("sitesLocked") instanceof Boolean locked)) throw new IllegalArgumentException();
        var sites = siteList(data.get("allowedSites"));
        if (locked && sites.isEmpty()) throw new IllegalArgumentException();
        d.setAllowedSites(sites);
        d.setSitesLocked(locked);
        d.setSiteSentAt(null);
        // 强安全模式优先，或上次确认丢失但设备已经持久化。
        if (locked || sites.equals(d.getPendingSites())) finishSites(d, false);
    }

    /** 撤销设备时同时清除凭据和当前会话。 */
    public void revoke(long id) {
        var owner = owners.currentId();
        var d = devices.findLockedByOwnerIdAndId(owner, id).orElseThrow();
        if (d.isRevoked()) return;
        connectors.findByOwnerIdAndDeviceId(owner, id).ifPresent(c -> c.setEnabled(false));
        d.setRevoked(true);
        d.setRefreshHash(null);
        d.setAccessHash(null);
        d.setSessionId(null);
    }

    private void report(DeviceEntity d, Object raw, Object descriptions) {
        if (!(raw instanceof List<?> list) || list.size() > 16) throw new IllegalArgumentException();
        var added = new LinkedHashSet<String>();
        for (var entry : list) {
            if (!(entry instanceof String scope) || !scope.matches("[a-z][a-z0-9_.-]{0,63}@[1-9][0-9]{0,8}")
                    || !added.add(scope)) throw new IllegalArgumentException();
        }
        // 只允许本地预配置的无参数查询声明只读语义，不能改写浏览器、ACP 等操作的权限。
        var reads = new HashMap<String, String>();
        if (descriptions != null) {
            if (!(descriptions instanceof Map<?, ?> map)) throw new IllegalArgumentException();
            for (var item : map.entrySet()) {
                if (!(item.getKey() instanceof String key) || !added.contains(key)
                        || !key.matches("(cli|http|mcp)[.][a-z][a-z0-9_-]{0,47}@[1-9][0-9]{0,8}")
                        || !(item.getValue() instanceof String text) || text.isBlank() || text.length() > 512)
                    throw new IllegalArgumentException();
                reads.put(key, text);
            }
        }
        // 全量快照替换，撤下的能力立即停用，重新声明时复用原记录。
        var rows = capabilities.findByOwnerIdAndDeviceId(d.getOwnerId(), d.getId());
        for (var row : rows) {
            row.setDeclared(added.remove(row.getScope()));
            row.setReadDescription(reads.get(row.getScope()));
        }
        for (var scope : added) {
            var row = new DeviceCapabilityEntity();
            row.setOwnerId(d.getOwnerId());
            row.setDeviceId(d.getId());
            row.setScope(scope);
            row.setReadDescription(reads.get(scope));
            row.setDeclared(true);
            capabilities.save(row);
        }
    }

    private void check(DeviceEntity d, String session) {
        if (!access.online(d) || !session.equals(d.getSessionId())) throw new TaskConflict();
    }

    /** 首帧校验独立访问凭据，之后的每一帧校验设备与连接代次。 */
    public Map<String, Object> receive(String session, long id, String type, Map<String, Object> data) {
        var d = devices.findLockedById(id).orElseThrow();
        if ("HELLO".equals(type)) {
            if (d.isRevoked() || !clock.instant().isBefore(d.getExpiresAt())
                    || !digest((String) data.get("access")).equals(d.getAccessHash())) throw new TaskConflict();
            reportSites(d, data);
            // 连接代次变更时重建设备模型列表。
            var models = new HashMap<String,List<String>>();
            if (data.get("acpModels") instanceof Map<?,?> reported) {
                reported.forEach((key,value) -> {
                    if (!(key instanceof String scope) || !AcpGateway.supports(scope)
                            || !(value instanceof List<?> ids) || ids.size() > 256
                            || ids.stream().anyMatch(v -> !(v instanceof String s) || s.isBlank() || s.length() > 256))
                        throw new IllegalArgumentException();
                    models.put(scope, ids.stream().map(String.class::cast).distinct().toList());
                });
            }
            d.setAcpModels(models);
            d.setSessionId(session);
            d.setAccessHash(null);
        } else check(d, session);
        d.setLastSeen(clock.instant());
        if (type.equals("HELLO") || type.equals("CAPABILITIES_UPDATED")) {
            report(d, data.get("capabilities"), data.get("readDescriptions"));
            String tag = Objects.toString(data.get("tag"),d.getTag());
            if (!tag.matches("[a-zA-Z0-9_-]{1,32}")) throw new IllegalArgumentException();
            d.setTag(tag);
            return Map.of("type", type.equals("HELLO") ? "WELCOME" : "EVENT_ACK",
                    "heartbeat", settings.getHeartbeat(), "offline", settings.getOffline());
        }
        if ("SITES_RESULT".equals(type)) {
            // 晚到的回执不能覆盖用户随后提交的版本。
            if (d.getSiteUpdateId() != null && d.getSiteUpdateId().equals(data.get("updateId"))) {
                boolean applied = "APPLIED".equals(data.get("status"));
                if (applied) {
                    d.setAllowedSites(d.getPendingSites());
                } else if (data.containsKey("allowedSites")) {
                    // 连续编辑时前一版可能已生效，但其回执已过期。失败时以客户端实际列表为准。
                    d.setAllowedSites(siteList(data.get("allowedSites")));
                }
                finishSites(d, !applied);
            }
            return Map.of();
        }
        if ("PING".equals(type)) return Map.of("type", "PONG");
        if ("ACP_EVENT".equals(type)) {
            acp.receive(d, data);
            return Map.of();
        }
        if ("TOOL_RESULT".equals(type)) return tools.result(d, data);
        if ("PONG".equals(type)) return Map.of();
        throw new TaskConflict();
    }

    /** 每次下发先重查设备是否仍然在线。 */
    public Map<String, Object> poll(String session, long id) {
        var d = devices.findLockedById(id).orElseThrow();
        check(d, session);
        // 先同步规则再放行新工具调用，未确认的配置在重连或超时后重投。
        if (d.getAllowedSites() != null && !d.isSitesLocked() && d.getPendingSites() != null
                && access.enabled(d.getOwnerId(), id).isPresent()) {
            if (d.getSiteSentAt() != null && d.getSiteSentAt().plusSeconds(15).isAfter(clock.instant()))
                return Map.of();
            d.setSiteSentAt(clock.instant());
            return Map.of("type", "SET_SITES", "updateId", d.getSiteUpdateId(), "allowedSites", d.getPendingSites());
        }
        var next = acp.poll(d);
        return next.isEmpty() ? tools.poll(d) : next;
    }

    /** 旧连接关闭时不得清除已重连的会话。 */
    public void disconnect(String session, long id) {
        acp.disconnect(id, session);
        devices.findLockedById(id).filter(d -> session.equals(d.getSessionId())).ifPresent(d -> d.setSessionId(null));
    }
}
