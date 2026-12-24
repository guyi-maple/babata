package cc.guyimaple.project.babata.task.service.impl;

import cc.guyimaple.project.agent.registry.service.AgentConnectorService;
import cc.guyimaple.project.agent.registry.service.AgentRegistry;
import cc.guyimaple.project.babata.model.service.ModelConnectorService;
import cc.guyimaple.project.babata.capability.service.CapabilitySearch;
import cc.guyimaple.project.babata.domain.task.*;
import cc.guyimaple.project.babata.security.service.OwnerContext;
import cc.guyimaple.project.babata.task.domain.entity.TaskProposalEntity;
import cc.guyimaple.project.babata.task.domain.repository.TaskProposalRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskRunRepository;
import cc.guyimaple.project.babata.task.service.ManualTaskService;
import cc.guyimaple.project.babata.task.service.TaskProposalService;
import cc.guyimaple.project.babata.tasksdk.*;
import cc.guyimaple.project.babata.tasksdk.service.TaskClient;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import java.util.stream.Collectors;

/** B1 单步委派只开放内置文本执行器，所有提交路径共享同一事务和来源锁。 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class DelegationServiceImpl implements TaskClient {
    private final OwnerContext owners;
    private final TaskProposalRepository rows;
    private final TaskProposalService proposals;
    private final ManualTaskService tasks;
    private final TaskRepository records;
    private final TaskRunRepository runs;
    private final CapabilitySearch search;
    private final AgentConnectorService connectors;
    private final AgentRegistry registry;
    private final ModelConnectorService models;

    /** 过滤设备和直接模型调用，只暴露已启用、具备模型凭据的内置版本。 */
    public List<Choice> choices() {
        return search.search("agent-connector:", 50).stream()
                .filter(c -> c.kind().equals("AGENT") && c.status().equals("AVAILABLE"))
                .limit(20).map(c -> new Choice(c.ref(), c.name(), c.description())).toList();
    }

    private Choice requireChoice(String ref) {
        return choices().stream().filter(c -> c.ref().equals(ref)).findFirst().orElseThrow(TaskConflict::new);
    }

    /** 预检固定单步输入；同一消息被赋予不同目标或执行器时拒绝覆盖。 */
    @Transactional
    public TaskCard preview(Delegation command) {
        if (command.input() == null || command.input().isBlank() || command.input().length() > 32000)
            throw new IllegalArgumentException();
        var choice = requireChoice(command.executorRef());
        var content = new ProposalContent(command.objective(), List.of("交付文本结果"),
                Map.of("executorName", choice.name(), "scope", "TEXT_ONLY"),
                new ProposalTrigger("IMMEDIATE", null, null, null), choice.ref(), command.input(), List.of());
        var draft = proposals.draft(command.conversationId(), command.messageId(), content);
        if (!content.equals(draft.content())) throw new TaskConflict();
        return card(Long.parseLong(draft.id()));
    }

    /** 首次确认在同一事务创建 Task、手动触发器、首轮 Run 和回执。拒绝后不可再次提交。 */
    @Transactional
    public TaskCard decide(long id, Decision decision) {
        var owner = owners.currentId();
        var row = rows.findLockedByOwnerIdAndId(owner, id).orElseThrow();
        if (decision.approved() == null || row.getRevision() != decision.revision()
                || !row.getDigest().equals(decision.digest())) throw new TaskConflict();
        // 回执重放不能重新解析已变更的候选，也不能再次启动。
        if (row.isRejected() || row.getTaskId() != null) {
            if (decision.approved() == row.isRejected()) throw new TaskConflict();
            return view(row);
        }
        if (!decision.approved()) {
            row.setRejected(true);
            return view(row);
        }
        var content = proposals.get(id).content();
        if (content.trigger() == null || !content.missing().isEmpty() || !"TEXT_ONLY".equals(content.constraints().get("scope"))
                || !"IMMEDIATE".equals(content.trigger().type())) throw new TaskConflict();
        var ref = requireChoice(content.executorRef()).ref();
        long connector = Long.parseLong(ref.substring("agent-connector:".length(), ref.indexOf('@')));
        // 使用发布时固定的模型修订复核地址白名单及凭据能否解析，全程不发起推理。
        var selected = connectors.select(connector);
        if (selected.agentVersionId() == null) throw new TaskConflict();
        models.forTask(registry.version(selected.agentId(), selected.agentVersionId()).modelRevisionId());
        var taskId = tasks.create(connector, content.objective(), null, null, true);
        // 在首次快照前收窄工具范围，后续从任务中心手动启动也不能扩大权限。
        var task = records.findByOwnerIdAndId(owner, taskId).orElseThrow();
        task.getPolicySnapshot().put("textOnly", true);
        long runId = tasks.start(taskId, "proposal-" + id, content.input());
        proposals.recordSubmission(id, decision.revision(), decision.digest(), taskId);
        row.setRunId(runId);
        return view(row);
    }

    /** 查询原始回执，不依赖当前连接器是否仍在线。 */
    public TaskCard card(long id) {
        return view(rows.findByOwnerIdAndId(owners.currentId(), id).orElseThrow());
    }

    private TaskCard view(TaskProposalEntity row) {
        var content = proposals.get(row.getId()).content();
        return new TaskCard(row.getId().toString(), row.getRevision(), row.getDigest(), content.objective(),
                content.input(), content.executorRef(), content.constraints().get("executorName"),
                row.isRejected() ? "REJECTED" : row.getTaskId() == null ? "PENDING" : "SUBMITTED",
                Objects.toString(row.getTaskId(), null), Objects.toString(row.getRunId(), null));
    }

    /** 批量读取本人最近的委派与首轮状态，查询不触发新任务。 */
    public String recent() {
        var owner = owners.currentId();
        var recent = rows.findTop10ByOwnerIdAndRunIdIsNotNullOrderBySubmittedAtDesc(owner);
        if (recent.isEmpty()) return "还没有通过 Babata 提交的任务。";
        var states = runs.findAllById(recent.stream().map(TaskProposalEntity::getRunId).toList()).stream()
                .filter(run -> owner.equals(run.getOwnerId())).collect(Collectors.toMap(r -> r.getId(), r -> r.getState().name()));
        return recent.stream().map(row -> "任务 " + row.getTaskId() + " · " + row.getContent().get("objective")
                + " · " + states.getOrDefault(row.getRunId(), "未知")).collect(Collectors.joining("\n\n"));
    }
}
