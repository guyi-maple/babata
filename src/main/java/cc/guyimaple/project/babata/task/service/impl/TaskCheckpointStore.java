package cc.guyimaple.project.babata.task.service.impl;

import cc.guyimaple.project.babata.security.auth.TaskAuthentication;
import cc.guyimaple.project.babata.task.service.ExecutionJournal;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.agent.ResumeState;
import org.springframework.ai.agent.RunIdentification;
import org.springframework.ai.agent.checkpoint.CheckpointStore;
import tools.jackson.databind.json.JsonMapper;

/** 将已完成工具轮次的 Spring AI 状态保存在当前持久步骤下。 */
@RequiredArgsConstructor
final class TaskCheckpointStore implements CheckpointStore {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final TaskAuthentication identity;
    private final ExecutionJournal journal;

    /** 一起保存工具序号和对话状态，恢复时不会把下一次调用当成前一次重放。 */
    @Override
    public void save(RunIdentification id, ResumeState state) {
        var data = JSON.createObjectNode();
        data.put("toolSequence", identity.toolSequence());
        data.put("state", JSON.writerFor(ResumeState.class).writeValueAsString(state));
        journal.save(identity.attempt(), id.runId(), data.toString());
    }

    /** 新尝试使用独立的框架运行标识，按持久步骤读取上一轮次的状态。 */
    @Override
    public ResumeState getLatestSnapshot(RunIdentification id) {
        var value = journal.restore(identity.attempt());
        if (value == null) return null;
        var data = JSON.readTree(value);
        identity.restoreToolSequence(data.get("toolSequence").asInt());
        return JSON.readValue(data.get("state").asString(), ResumeState.class);
    }

    /** 框架结束早于平台事务提交，保留历史快照直至平台归档，终态步骤不再领取。 */
    @Override
    public void delete(RunIdentification id) {
        // 追加式检查点不由框架单独删除。
    }
}
