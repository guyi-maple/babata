package cc.guyimaple.project.babata.task.service.impl;

import cc.guyimaple.project.babata.task.domain.ProposalContent;
import cc.guyimaple.project.babata.task.web.response.TaskProposal;
import cc.guyimaple.project.babata.task.domain.entity.TaskProposalEntity;
import cc.guyimaple.project.babata.common.exception.TaskConflict;
import cc.guyimaple.project.babata.security.domain.repository.AccountRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskProposalRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskRepository;
import cc.guyimaple.project.babata.security.service.OwnerContext;
import cc.guyimaple.project.babata.task.service.TaskProposalService;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.ZoneId;
import java.util.HexFormat;
import java.util.Map;

/** 用来源去重、行锁和内容摘要保证草稿及回执的一致性，不在保存草稿时启动任务。 */
@Service
@RequiredArgsConstructor
@Transactional
public class TaskProposalServiceImpl implements TaskProposalService {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).build();
    private final OwnerContext owners;
    private final AccountRepository accounts;
    private final TaskProposalRepository proposals;
    private final TaskRepository tasks;
    private final Clock clock;

    /** 串行处理同一账户的首次创建，来源重放始终读回当前修订。 */
    @Override
    public TaskProposal draft(long conversationId, long messageId, ProposalContent content) {
        if (conversationId <= 0 || messageId <= 0) throw new IllegalArgumentException();
        var owner = owners.currentId();
        // 首次插入尚无提案可锁，使用账户锁覆盖查重到落库的窗口。
        accounts.findLockedById(owner).orElseThrow();
        var prior = proposals.findByOwnerIdAndConversationIdAndMessageId(owner, conversationId, messageId);
        if (prior.isPresent()) return view(prior.get());
        var row = new TaskProposalEntity();
        row.setOwnerId(owner);
        row.setConversationId(conversationId);
        row.setMessageId(messageId);
        replace(row, content);
        return view(proposals.save(row));
    }

    /** 拒绝覆盖已提交内容或其他轮次的新修订。 */
    @Override
    public TaskProposal revise(long id, long revision, ProposalContent content) {
        var row = locked(id, revision);
        if (row.isRejected() || row.getTaskId() != null) throw new TaskConflict();
        replace(row, content);
        return view(row);
    }

    /** 只向所属账户返回提案视图。 */
    @Override
    @Transactional(readOnly = true)
    public TaskProposal get(long id) {
        return view(proposals.findByOwnerIdAndId(owners.currentId(), id).orElseThrow());
    }

    /** 仅由任务提交事务调用，拒绝缺项、内容变化及不同任务覆盖。 */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public TaskProposal recordSubmission(long id, long revision, String digest, long taskId) {
        var row = locked(id, revision);
        if (row.isRejected() || !row.getDigest().equals(digest) || !view(row).content().missing().isEmpty()) throw new TaskConflict();
        if (row.getTaskId() != null) {
            if (row.getTaskId() != taskId) throw new TaskConflict();
            return view(row);
        }
        // 与任务写入使用同一事务，跨账户引用同时由数据库组合外键防护。
        tasks.findByOwnerIdAndId(row.getOwnerId(), taskId).orElseThrow();
        row.setTaskId(taskId);
        row.setSubmittedAt(clock.instant());
        return view(row);
    }

    private TaskProposalEntity locked(long id, long revision) {
        var row = proposals.findLockedByOwnerIdAndId(owners.currentId(), id).orElseThrow();
        if (row.getRevision() != revision) throw new TaskConflict();
        return row;
    }

    private void replace(TaskProposalEntity row, ProposalContent content) {
        if (content == null) throw new IllegalArgumentException();
        // 允许澄清中的草稿暂缺执行引用，完整提案须给出可解释的触发条件。
        if (content.missing().isEmpty()) {
            var trigger = content.trigger();
            if (content.executorRef() == null || content.executorRef().isBlank() || trigger == null
                    || trigger.type() == null || content.acceptance().isEmpty()
                    || content.acceptance().stream().anyMatch(String::isBlank)) throw new IllegalArgumentException();
            if (!"AT".equals(trigger.type()) && trigger.executeAt() != null) throw new IllegalArgumentException();
            boolean valid = switch (trigger.type()) {
                case "AT" -> trigger.executeAt() != null && trigger.executeAt().isAfter(clock.instant())
                        && trigger.cron() == null && trigger.event() == null && trigger.timezone() == null;
                case "IMMEDIATE", "MANUAL" -> trigger.cron() == null && trigger.timezone() == null && trigger.event() == null;
                case "CRON" -> (trigger.event() == null || "WORKFLOW".equals(content.constraints().get("scope"))
                        && !trigger.event().isBlank()) && CronExpression.isValidExpression(trigger.cron())
                        && trigger.timezone() != null && ZoneId.getAvailableZoneIds().contains(trigger.timezone());
                case "EVENT" -> trigger.cron() == null && trigger.timezone() == null
                        && trigger.event() != null && !trigger.event().isBlank();
                default -> false;
            };
            if (!valid) throw new IllegalArgumentException();
        }
        // 规范化映射键顺序，使相同约束按不同顺序传入时得到同一摘要。
        var data = JSON.convertValue(content, new TypeReference<Map<String, Object>>() {});
        var bytes = JSON.writeValueAsBytes(data);
        if (bytes.length > 65536) throw new IllegalArgumentException();
        try {
            row.setDigest(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        row.setContent(data);
        row.setRevision(row.getRevision() + 1);
    }

    private TaskProposal view(TaskProposalEntity row) {
        return new TaskProposal(row.getId().toString(), row.getConversationId().toString(),
                row.getMessageId().toString(), row.getRevision(), JSON.convertValue(row.getContent(), ProposalContent.class),
                row.getDigest(), row.getTaskId() == null ? null : row.getTaskId().toString(), row.getSubmittedAt());
    }
}
