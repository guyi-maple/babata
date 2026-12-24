package cc.guyimaple.project.babata.capability.service.impl;

import cc.guyimaple.project.babata.capability.service.ExecutionCatalog;

import cc.guyimaple.project.babata.capability.domain.dto.CapabilityCandidate;
import cc.guyimaple.project.babata.capability.provider.BuiltinTool;
import cc.guyimaple.project.babata.capability.provider.CapabilityProvider;
import cc.guyimaple.project.babata.capability.service.CapabilitySearch;
import cc.guyimaple.project.babata.security.service.OwnerContext;
import static cc.guyimaple.project.babata.capability.provider.CapabilityBinding.candidate;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/** 汇总账户可见的来源、执行策略与目录发布状态，只映射白名单字段。 */
@Service
@RequiredArgsConstructor
public class CapabilitySearchImpl implements CapabilitySearch {
    private final ExecutionCatalog execution;
    private final OwnerContext owners;
    private final cc.guyimaple.project.babata.capability.service.resource.ResourceCatalog resources;
    private final List<CapabilityProvider> providers;

    /** 仅筛选助手类型，执行时仍须独立检查可用状态和授权。 */
    @Override
    @Transactional(readOnly = true)
    public List<CapabilityCandidate> assistants() {
        return catalog().stream().filter(c -> Set.of("AGENT", "LOCAL_ACP").contains(c.kind())).toList();
    }

    /** 先按认证账户筛选，再匹配关键词并稳定截断。状态仅供规划参考。 */
    @Override
    @Transactional(readOnly = true)
    public List<CapabilityCandidate> search(String query, int limit) {
        if (limit < 1 || limit > 50 || query == null || query.length() > 128) throw new IllegalArgumentException();
        var results = catalog();
        var term = query.strip().toLowerCase(Locale.ROOT);
        return results.stream().filter(c -> String.join(" ", c.ref(), c.kind(), c.name(), c.description(),
                        Objects.toString(c.deviceName(), ""), Objects.toString(c.toolId(), ""))
                .toLowerCase(Locale.ROOT).contains(term))
                .sorted(Comparator.comparing((CapabilityCandidate c) -> !"AVAILABLE".equals(c.status()))
                        .thenComparing(c -> !c.name().equalsIgnoreCase(term))
                        .thenComparing(CapabilityCandidate::ref))
                .limit(limit).toList();
    }

    /** 按目标中的引用、名称、设备和描述匹配度排序，保留少量不可用原因。 */
    @Override
    @Transactional(readOnly = true)
    public List<CapabilityCandidate> discover(String goal) {
        if (goal == null || goal.isBlank()) throw new IllegalArgumentException();
        var text = goal.toLowerCase(Locale.ROOT);
        return catalog().stream().filter(c -> !"MODEL".equals(c.kind()))
                .filter(c -> !"RESOURCE".equals(c.kind()) || "PUBLISHED".equals(c.publication()))
                .sorted(Comparator.comparingInt((CapabilityCandidate c) -> rank(c, text))
                        .thenComparing(c -> !"AVAILABLE".equals(c.status())).thenComparing(CapabilityCandidate::ref))
                .limit(20).toList();
    }

    private int rank(CapabilityCandidate c, String text) {
        if (text.contains(c.ref().toLowerCase(Locale.ROOT))) return 0;
        if (text.contains(c.name().toLowerCase(Locale.ROOT)) || c.deviceName() != null
                && text.contains(c.deviceName().toLowerCase(Locale.ROOT))) return 1;
        var description = (c.name() + " " + c.description()).toLowerCase(Locale.ROOT);
        for (int i = 0; i+1 < description.length(); i++)
            if (text.contains(description.substring(i,i+2))) return 2;
        return 3;
    }

    /** 不返回其他账户或已经撤下的候选。 */
    @Override
    @Transactional(readOnly = true)
    public CapabilityCandidate resolve(String ref) {
        return catalog().stream().filter(c -> c.ref().equals(ref)).findFirst().orElseThrow();
    }

    private List<CapabilityCandidate> catalog() {
        var owner = owners.currentId();
        var results = new ArrayList<CapabilityCandidate>();
        // 目录只读，适配器显式声明可见性。授权与可发现性分开核验。
        BuiltinTool.catalog().values().forEach(t -> addProvider(owner, results, t, true));
        for (var provider : providers)
            if (provider.visibleTo(owner)) addProvider(owner, results, provider, false);
        results.addAll(resources.candidates());
        return execution.complete(owner, results);
    }

    private void addProvider(long owner, List<CapabilityCandidate> results, CapabilityProvider provider, boolean builtin) {
        var d = provider.descriptor();
        var ref = builtin ? d.ref() : d.providerRef();
        results.add(candidate(owner, ref, builtin ? "TOOL" : "PROVIDER", d.code(), d.description(),
                d.inputSchema(), d.outputSchema(), builtin || provider.authorized(owner) ? "AVAILABLE" : "MISSING_PERMISSION",
                null, null, null, null, d.policy()));
    }

    /** 批量解析计划引用，避免逐节点重建目录。 */
    @Override
    @Transactional(readOnly = true)
    public List<CapabilityCandidate> resolveAll(Set<String> refs) {
        return catalog().stream().filter(c -> refs.contains(c.ref())).toList();
    }

}
