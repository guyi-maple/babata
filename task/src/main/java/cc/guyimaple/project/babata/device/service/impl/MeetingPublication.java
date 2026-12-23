package cc.guyimaple.project.babata.device.service.impl;

import cc.guyimaple.project.babata.security.domain.repository.PermissionGrantRepository;
import cc.guyimaple.project.babata.device.domain.repository.MeetingRecordRepository;
import cc.guyimaple.project.babata.task.domain.entity.TaskWaitEntity;
import cc.guyimaple.project.babata.task.domain.repository.TaskStepRepository;
import cc.guyimaple.project.babata.task.service.ExternalApproval;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import java.time.Clock;
import java.util.Map;

/** 审批中心扩展点，只登记已授权的纪要发布，外部请求在提交后执行。 */
@Service
@RequiredArgsConstructor
public class MeetingPublication implements ExternalApproval {
    static final String SCOPE = "feishu.minutes@1";
    private final MeetingRecordRepository meetings;
    private final TaskStepRepository steps;
    private final cc.guyimaple.project.babata.capability.domain.repository.CapabilityInvocationRepository invocations;
    private final PermissionGrantRepository grants;
    private final MeetingProvider provider;
    private final Clock clock;

    /** 匹配纪要写入能力。 */
    public boolean supports(String kind) { return SCOPE.equals(kind); }

    /** 消费前核对账户、目标、正文和该会议专属的单次授权。 */
    public boolean permitted(TaskWaitEntity wait) {
        var m = meetings.findByOwnerIdAndPublicationId(wait.getOwnerId(),wait.getRunId()).orElse(null);
        return m!=null && "PENDING".equals(m.getPhase()) && wait.getCorrelation().equals(m.getTarget())
                && provider.folders(m).contains(m.getTarget()) && clock.instant().isBefore(m.getRetentionUntil())
                && steps.findByOwnerIdAndRunIdOrderById(wait.getOwnerId(),wait.getRunId()).getFirst()
                .getInput().get("text").equals(provider.render(m))
                && grants.findById(wait.getGrantId()).filter(g -> g.getOwnerId().equals(wait.getOwnerId())
                && g.getResourceId().equals(m.getId()) && SCOPE.equals(g.getScope()) && g.getRevokedAt()==null
                && g.getUsedCalls()==0 && g.getOrigin().equals(m.getTarget()) && clock.instant().isBefore(g.getExpiresAt())).isPresent();
    }

    /** 冻结发布键，等待后台领取。 */
    public void enqueue(TaskWaitEntity wait) {
        var m = meetings.findByOwnerIdAndPublicationId(wait.getOwnerId(),wait.getRunId()).orElseThrow();
        m.setBusinessKey(provider.key(m));
        m.setPhase("PUBLISH");
        m.setDueAt(clock.instant());
    }

    /** 未消费的审批失效后恢复预览。 */
    public void release(TaskWaitEntity wait) {
        meetings.findByOwnerIdAndPublicationId(wait.getOwnerId(),wait.getRunId())
                .filter(m -> "PENDING".equals(m.getPhase())).ifPresent(m -> m.setPhase("REVIEW"));
    }

    /** 返回原调用状态，未获回执不标为成功。 */
    public Map<String,Object> receipt(TaskWaitEntity wait) {
        // 审批已消费但在派发之前撤权时，没有任何已登记的对外调用。
        var m = meetings.findByOwnerIdAndPublicationId(wait.getOwnerId(),wait.getRunId()).orElse(null);
        if (m==null) return Map.of();
        boolean sent = m.getBusinessKey()!=null
                && invocations.findByOwnerIdAndIdempotencyKey(wait.getOwnerId(),m.getBusinessKey()).isPresent();
        return Map.of("calls",sent ? 1 : 0,"result",m.getPhase());
    }
}
