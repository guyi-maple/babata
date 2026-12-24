package cc.guyimaple.project.babata.task.service.impl;

import cc.guyimaple.project.babata.task.domain.entity.GatewayPublicationEntity;
import cc.guyimaple.project.babata.common.exception.TaskConflict;
import cc.guyimaple.project.babata.security.domain.repository.AccountRepository;
import cc.guyimaple.project.babata.task.domain.repository.GatewayCallRepository;
import cc.guyimaple.project.babata.task.domain.repository.GatewayPublicationRepository;
import cc.guyimaple.project.babata.capability.service.resource.ResourceCatalog;
import cc.guyimaple.project.babata.security.service.OwnerContext;
import cc.guyimaple.project.babata.task.service.CapabilityGateway;
import cc.guyimaple.project.babata.task.service.ResourceInvocations;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/** 复用网关的操作键、审批、投递和回执，避免建立第二条执行路径。 */
@Service
@RequiredArgsConstructor
public class ResourceInvocationsImpl implements ResourceInvocations {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final ResourceCatalog catalog;
    private final CapabilityGateway gateway;
    private final OwnerContext owners;
    private final AccountRepository accounts;
    private final GatewayPublicationRepository publications;
    private final GatewayCallRepository calls;
    private final TransactionTemplate transactions;

    /** 当前账户可调用列表与模型检索使用相同的发布授权检查。 */
    public List<Map<String, Object>> available(long resourceId) {
        catalog.requireOwned(resourceId);
        return search(Long.toString(resourceId), "", Integer.MAX_VALUE, ref -> true);
    }

    private List<Map<String, Object>> search(String resourceId, String query, int limit, java.util.function.Predicate<String> allowed) {
        if (query.length() > 128 || limit < 1) throw new IllegalArgumentException();
        var grants = publications.findByOwnerId(owners.currentId()).stream()
                .filter(GatewayPublicationEntity::isEnabled)
                .collect(Collectors.toMap(GatewayPublicationEntity::getRef, Function.identity()));
        var results = new ArrayList<Map<String, Object>>();
        for (var c : catalog.candidates()) {
            if (!allowed.test(c.ref())) continue;
            var grant = grants.get(c.ref());
            if (grant == null || !grant.getBinding().equals(c.binding())) continue;
            var id = c.resourceTarget().resourceId();
            if (resourceId != null && !resourceId.equals(id)) continue;
            if (!String.join(" ", c.ref(), c.name(), c.description()).toLowerCase(Locale.ROOT)
                    .contains(query.toLowerCase(Locale.ROOT))) continue;
            results.add(Map.of("resourceId", id, "resourceName", c.name(), "description", c.description(),
                    "capability", c.ref().substring(c.ref().lastIndexOf('/') + 1), "risk", c.policy().risk(),
                    "effect", c.policy().effect(), "inputSchema", c.inputSchema(), "binding", c.binding(),
                    "publicationRevision", grant.getRevision()));
            if (results.size() == limit) break;
        }
        return results;
    }

    /** HTTP 只接受实例、能力、输入和请求号，禁止自行提供授权状态。 */
    public Map<String, Object> submit(JsonNode request) {
        if (!request.isObject() || !request.propertyNames().equals(Set.of("invocationId", "resourceId", "capability", "input")))
            throw new IllegalArgumentException();
        return invoke(request, false);
    }

    /** 模型检索最多返回五十个目标，调用时携带宿主保留的绑定和发布版本。 */
    public JsonNode tool(JsonNode request, java.util.function.Predicate<String> allowed) {
        if ("search".equals(request.path("action").asString(""))) {
            int limit = request.path("limit").asInt(10);
            if (limit > 50) throw new IllegalArgumentException();
            return JSON.valueToTree(search(null, request.path("query").asString(""), limit, allowed));
        }
        if (!"invoke".equals(request.path("action").asString(""))) throw new IllegalArgumentException();
        if (!allowed.test("resource/" + text(request, "resourceId") + "/" + text(request, "capability")))
            throw new AccessDeniedException("Resource unavailable");
        return JSON.valueToTree(invoke(request, true));
    }

    private String key(String id) {
        if (!id.matches("[a-zA-Z0-9_-][a-zA-Z0-9_.-]{0,109}")) throw new IllegalArgumentException();
        return "resource/" + id;
    }

    private String text(JsonNode request, String name) {
        if (!request.path(name).isString()) throw new IllegalArgumentException();
        return request.path(name).asString();
    }

    private Map<String, Object> invoke(JsonNode request, boolean tool) {
        String id = text(request, "invocationId");
        if (tool != id.startsWith("ai-")) throw new IllegalArgumentException();
        String operation = key(id);
        String resource = text(request, "resourceId");
        String capability = text(request, "capability");
        if (!resource.matches("[1-9][0-9]{0,18}") || !capability.matches("[a-zA-Z0-9_.-]{1,128}@[1-9][0-9]{0,9}")
                || !request.path("input").isObject()) throw new IllegalArgumentException();
        var ref = "resource/" + resource + "/" + capability;
        var input = request.get("input");
        long owner = owners.currentId();
        // 同一账户先串行检查原键。地址变更和撤权后仍能读取原结果。
        var prepared = transactions.execute(tx -> {
            accounts.findLockedById(owner).orElseThrow();
            var prior = calls.findByOwnerIdAndOperationKey(owner, operation);
            if (prior.isPresent()) {
                var old = prior.get();
                if (!old.getRef().equals(ref) || !input.equals(JSON.readTree(old.getPayload()))) throw new TaskConflict();
                return null;
            }
            catalog.requireOwned(Long.parseLong(resource));
            var candidate = catalog.candidates().stream().filter(c -> ref.equals(c.ref())).findFirst()
                    .orElseThrow(() -> new AccessDeniedException("Resource unavailable"));
            var grant = publications.findByOwnerIdAndRef(owner, ref).filter(GatewayPublicationEntity::isEnabled)
                    .orElseThrow(() -> new AccessDeniedException("Publication required"));
            if (!candidate.binding().equals(grant.getBinding()) || tool && (!candidate.binding().equals(text(request, "binding"))
                    || grant.getRevision() != request.path("publicationRevision").asLong(-1))) throw new TaskConflict();
            var body = JSON.createObjectNode().put("ref", ref).put("binding", candidate.binding());
            body.set("input", input);
            var receipt = gateway.prepare(operation, body);
            return candidate.requiresApproval() ? null : receipt;
        });
        // 网关先提交授权检查和投递状态，网络调用不持有账户锁。
        if (prepared != null) {
            var decision = JSON.createObjectNode().put("approved", true).put("digest", (String) prepared.get("digest"));
            return response(id, gateway.decide(Long.parseLong((String) prepared.get("id")), decision));
        }
        return get(id);
    }

    /** 按账户查找原回执，仅允许对账与状态推进。 */
    public Map<String, Object> get(String invocationId) {
        var row = calls.findByOwnerIdAndOperationKey(owners.currentId(), key(invocationId)).orElseThrow();
        return response(invocationId, gateway.inspect(row.getId(), false));
    }

    private Map<String, Object> response(String id, Map<String, Object> receipt) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("invocationId", id);
        result.put("callId", receipt.get("id"));
        for (String field : List.of("resourceId", "traceId", "status", "output", "errorCode", "durationMs"))
            if (receipt.get(field) != null) result.put(field, receipt.get(field));
        return result;
    }

    /** 使用与调用列表相同的有效性检查，不受模型检索的分页上限影响。 */
    public boolean published(long resourceId) {
        return !search(Long.toString(resourceId), "", 1, ref -> true).isEmpty();
    }
}
