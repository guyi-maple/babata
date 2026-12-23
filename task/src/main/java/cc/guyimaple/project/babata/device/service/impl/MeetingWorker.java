package cc.guyimaple.project.babata.device.service.impl;

import cc.guyimaple.project.babata.security.domain.repository.PermissionGrantRepository;
import cc.guyimaple.project.babata.device.domain.entity.*;
import cc.guyimaple.project.babata.device.domain.repository.*;
import cc.guyimaple.project.babata.domain.task.ExecutionState;
import cc.guyimaple.project.babata.task.domain.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** 单实例轮询持久化会议进度；外部请求不占用数据库事务。 */
@Service
@RequiredArgsConstructor
public class MeetingWorker {
    private final TransactionTemplate tx;
    private final MeetingRecordRepository meetings;
    private final ArtifactRepository artifacts;
    private final DeviceRepository devices;
    private final TaskRepository tasks;
    private final TaskRunRepository runs;
    private final TaskWaitRepository waits;
    private final PermissionGrantRepository grants;
    private final CommandGateway gateway;
    private final cc.guyimaple.project.babata.capability.service.CapabilityDispatcher capabilities;
    private final MeetingProvider provider;
    private final Clock clock;
    private final AudioStorage storage;
    private final AtomicBoolean busy = new AtomicBoolean();
    @Value("${babata.tasks.enabled:true}") private boolean enabled;

    @Scheduled(fixedDelay=1500)
    void schedule() {
        if (enabled && busy.compareAndSet(false,true)) Thread.startVirtualThread(() -> {
            try { cleanup(); tick(); } finally { busy.set(false); }
        });
    }

    private boolean active(MeetingRecordEntity m, boolean publish) {
        var owner = m.getOwnerId();
        var id = publish ? m.getPublicationId() : m.getRunId();
        var run = runs.findByOwnerIdAndId(owner,id).orElseThrow();
        if (run.getState()!=ExecutionState.WAITING_EVENT) return false;
        var task = tasks.findByOwnerIdAndId(owner,m.getTaskId()).orElseThrow();
        boolean ok = provider.version(m.isLive()).equals(task.getPolicySnapshot().get("providerVersion"))
                && clock.instant().isBefore(run.getDeadline()) && clock.instant().isBefore(m.getRetentionUntil())
                && devices.findById(m.getDeviceId()).filter(d -> !d.isRevoked()).isPresent();
        if (publish) {
            var wait = waits.findByOwnerIdAndRunIdAndInvocationIdIsNotNull(owner,id).orElseThrow();
            ok &= wait.getConsumedAt()!=null && "APPROVED".equals(wait.getDecision())
                    && provider.key(m).equals(m.getBusinessKey()) && provider.folders(m).contains(m.getTarget())
                    && grants.findById(wait.getGrantId()).filter(g -> g.getRevokedAt()==null
                    && g.getOrigin().equals(m.getTarget()) && clock.instant().isBefore(g.getExpiresAt())).isPresent();
        }
        if (!ok) gateway.finish(owner,id,"FAILED","EXPIRED_OR_REVOKED");
        return ok;
    }

    private MeetingRecordEntity claim() {
        var m = meetings.findFirstByPhaseInAndDueAtLessThanEqualOrderByDueAt(
                List.of("ASR","NOTES","PUBLISH","PUBLISHING"),clock.instant()).orElse(null);
        if (m==null) return null;
        // 进程可能在飞书收到请求后崩溃，任何失去回执的写入只能核对。
        if ("PUBLISHING".equals(m.getPhase())) {
            m.setPhase("UNKNOWN_EFFECT");
            capabilities.settleMinutes(m.getOwnerId(),m.getBusinessKey(),m.getPhase(),m.getDocumentId());
            return null;
        }
        boolean publish = "PUBLISH".equals(m.getPhase());
        if (!active(m,publish)) {
            m.setPhase("CANCELLED");
            return null;
        }
        if (publish) {
            var wait = waits.findByOwnerIdAndRunIdAndInvocationIdIsNotNull(m.getOwnerId(),m.getPublicationId()).orElseThrow();
            capabilities.reserveMinutes(m.getOwnerId(),wait.getGrantId(),m.getId(),m.getTarget(),m.getBusinessKey());
            m.setPhase("PUBLISHING");
        }
        m.setDueAt(clock.instant().plusSeconds(360));
        return m;
    }

    /** 每轮最多提交一个音频窗口或一次外部操作，迟到响应不覆盖新状态。 */
    public void tick() {
        var work = tx.execute(s -> claim());
        if (work==null) return;
        var phase = work.getPhase();
        try {
            switch (phase) {
                case "ASR" -> provider.transcribe(work,artifacts.findByOwnerIdAndMeetingId(work.getOwnerId(),work.getId())
                        .filter(a -> "READY".equals(a.getStatus())).orElseThrow());
                case "NOTES" -> provider.summarize(work);
                case "PUBLISHING" -> provider.publish(work);
                default -> throw new IllegalStateException();
            }
        } catch (Exception e) {
            work.setPhase("PUBLISHING".equals(phase) ? "UNKNOWN_EFFECT" : phase+"_FAILED");
        }
        tx.executeWithoutResult(s -> {
            var m = meetings.findLockedByOwnerIdAndId(work.getOwnerId(),work.getId()).orElseThrow();
            if (m.getVersion()!=work.getVersion() || !phase.equals(m.getPhase())) return;
            if (!"PUBLISHING".equals(phase) && !active(m,false)) {
                m.setPhase("CANCELLED");
                return;
            }
            m.setDueAt(clock.instant().plusSeconds(work.getOperation()==null ? 0 : 10));
            m.setOperation(work.getOperation());
            m.setPhase(work.getPhase());
            m.setNotes(work.getNotes());
            m.setSegments(new ArrayList<>(work.getSegments()));
            m.setUrl(work.getUrl());
            m.setDocumentId(work.getDocumentId());
            if ("PUBLISHING".equals(phase))
                capabilities.settleMinutes(m.getOwnerId(),m.getBusinessKey(),m.getPhase(),m.getDocumentId());
            if ("REVIEW".equals(m.getPhase())) gateway.finish(m.getOwnerId(),m.getRunId(),"SUCCEEDED","纪要待核对");
            if ("PUBLISHED".equals(m.getPhase())) gateway.finish(m.getOwnerId(),m.getPublicationId(),"SUCCEEDED",m.getUrl());
        });
    }

    /** 到期清除会议正文，并在分片签名失效后清扫暂存对象。 */
    public void cleanup() {
        tx.executeWithoutResult(s -> meetings.findFirstByPhaseNotAndRetentionUntilBeforeOrderByRetentionUntil("DELETED",clock.instant())
                .ifPresent(m -> {
                    m.setPhase("DELETED");
                    m.setParticipants("");
                    m.setNotes(null);
                    m.setSegments(List.of());
                    artifacts.findByOwnerIdAndMeetingId(m.getOwnerId(),m.getId()).ifPresent(a -> {
                        a.setStatus("DELETED");
                        if (a.getCleanupAt()==null) a.setCleanupAt(clock.instant());
                    });
                }));
        tx.executeWithoutResult(s -> artifacts.findFirstByCleanupAtLessThanEqualOrderByCleanupAt(clock.instant()).ifPresent(a -> {
            try {
                if ("UPLOADING".equals(a.getStatus())) a.setStatus("FAILED");
                storage.clean(a);
                a.setCleanupAt(null);
            } catch (Exception e) { a.setCleanupAt(clock.instant().plusSeconds(60)); }
        }));
    }
}
