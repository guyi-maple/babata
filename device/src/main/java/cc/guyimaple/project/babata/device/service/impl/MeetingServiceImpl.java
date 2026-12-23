package cc.guyimaple.project.babata.device.service.impl;

import cc.guyimaple.project.babata.common.domain.entity.PermissionGrantEntity;
import cc.guyimaple.project.babata.common.domain.repository.PermissionGrantRepository;
import cc.guyimaple.project.babata.device.domain.entity.*;
import cc.guyimaple.project.babata.device.domain.repository.*;
import cc.guyimaple.project.babata.device.service.MeetingService;
import cc.guyimaple.project.babata.domain.task.*;
import cc.guyimaple.project.babata.domain.task.service.TaskRunService;
import cc.guyimaple.project.babata.security.service.OwnerContext;
import cc.guyimaple.project.babata.task.domain.entity.*;
import cc.guyimaple.project.babata.task.domain.repository.*;
import cc.guyimaple.project.babata.task.service.WaitService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.util.*;
import static cc.guyimaple.project.babata.domain.task.ExecutionState.*;

/** 录音与发布各绑定一次独立运行，会议记录串联两次操作。 */
@Service
@RequiredArgsConstructor
@Transactional(rollbackFor=Exception.class)
public class MeetingServiceImpl implements MeetingService {
    private final OwnerContext owners;
    private final Clock clock;
    private final DeviceRepository devices;
    private final DeviceCommandRepository commands;
    private final MeetingRecordRepository meetings;
    private final ArtifactRepository artifacts;
    private final CommandGateway gateway;
    private final TaskRepository tasks;
    private final TaskRunRepository runs;
    private final TaskStepRepository steps;
    private final TaskWaitRepository waits;
    private final PermissionGrantRepository grants;
    private final OutboxRepository outbox;
    private final WaitService approvals;
    private final TaskRunService control;
    private final AudioStorage storage;
    private final cc.guyimaple.project.babata.capability.service.CapabilityDispatcher capabilities;
    private final MeetingProvider provider;

    /** 冻结手机与授权，网络请求在事务提交后由网关投递。 */
    public String create(Map<String,String> body) {
        long owner = owners.currentId();
        var d = devices.findLockedByOwnerIdAndId(owner,Long.valueOf(body.get("deviceId"))).orElseThrow();
        var grant = gateway.authorize(owner,d.getId(),CommandGateway.AUDIO);
        var m = new MeetingRecordEntity();
        m.setParticipants(body.getOrDefault("participants","待确认"));
        m.setLive("true".equals(body.get("live")));
        int days = Integer.parseInt(body.getOrDefault("days","7"));
        if (d.isRevoked() || days<1 || days>30 || m.getParticipants().length()>500
                || m.isLive() && (!"true".equals(body.get("consent")) || !provider.enabled(owner)))
            throw new TaskConflict();
        grant.setUsedCalls(grant.getUsedCalls()+1);
        var task = new TaskEntity();
        task.setOwnerId(owner);
        task.setObjective("会议录音与纪要");
        task.setExecutorRef(CommandGateway.AUDIO);
        task.setState(TaskState.ACTIVE);
        task.setPolicySnapshot(Map.of("deviceTag",d.getTag(),"deviceId",d.getId().toString(),
                "agent","meeting-notes@1","live",m.isLive(),"providerVersion",provider.version(m.isLive())));
        tasks.save(task);
        m.setTaskId(task.getId());
        m.setOwnerId(owner);
        m.setDeviceId(d.getId());
        m.setDueAt(clock.instant());
        m.setRetentionUntil(clock.instant().plus(Duration.ofDays(days)));
        m.setPhase("REQUESTED");
        var run = launch(m,task.getPolicySnapshot(),false);
        m.setRunId(run.getId());
        meetings.save(m);
        gateway.queue(d.getId(),run,grant.getId(),"record",Map.of("recordingId",m.getId().toString(),
                "retentionUntil",m.getRetentionUntil().toString(),"live",m.isLive()));
        return m.getId().toString();
    }

    private TaskRunEntity launch(MeetingRecordEntity m, Map<String,Object> policy, boolean publish) {
        var run = new TaskRunEntity();
        run.setOwnerId(m.getOwnerId());
        run.setTaskId(m.getTaskId());
        run.setTriggerKey(UUID.randomUUID().toString());
        run.setPlanVersion(1);
        run.setDeadline(clock.instant().plusSeconds(publish ? 900 : 14400));
        run.setVersionSnapshot(Map.of("kind","device","policy",policy,"approvalKind",MeetingPublication.SCOPE));
        run.setState(publish ? WAITING_USER : WAITING_EVENT);
        runs.save(run);
        var step = new TaskStepEntity();
        step.setOwnerId(m.getOwnerId());
        step.setRunId(run.getId());
        step.setPlanVersion(1);
        step.setLogicalStepId("main");
        step.setExecutorRef(publish ? MeetingPublication.SCOPE : CommandGateway.AUDIO);
        step.setStatus(run.getState());
        step.setDueAt(clock.instant());
        step.setInput(Map.of("text",publish ? provider.render(m) : "等待手机确认"));
        steps.save(step);
        if (publish) {
            m.setPublicationId(run.getId());
            approvals.register(run,step);
        } else {
            var wait = new TaskWaitEntity();
            wait.setOwnerId(m.getOwnerId());
            wait.setRunId(run.getId());
            wait.setStepId(step.getId());
            wait.setKind(CommandGateway.AUDIO);
            wait.setCorrelation(run.getId().toString());
            wait.setPhase("DEVICE");
            wait.setExpiresAt(run.getDeadline());
            step.setReason("DEVICE");
            waits.save(wait);
        }
        return run;
    }

    /** 按账户批量组装，隐藏对象键、签名和凭据。 */
    @Transactional(readOnly=true)
    public List<Map<String,Object>> list() {
        var owner = owners.currentId();
        var rows = meetings.findTop100ByOwnerIdOrderByIdDesc(owner);
        var audio = new HashMap<Long,ArtifactEntity>();
        if (!rows.isEmpty()) artifacts.findByOwnerIdAndMeetingIdIn(owner,rows.stream().map(MeetingRecordEntity::getId).toList())
                .forEach(a -> audio.put(a.getMeetingId(),a));
        return rows.stream().filter(m -> !"DELETED".equals(m.getPhase()) && clock.instant().isBefore(m.getRetentionUntil())).map(m -> {
            Map<String,Object> v = new LinkedHashMap<>();
            v.put("id",m.getId().toString());
            v.put("runId",m.getRunId().toString());
            v.put("publicationId",Objects.toString(m.getPublicationId(),""));
            v.put("participants",m.getParticipants());
            v.put("phase",m.getPhase());
            v.put("live",m.isLive());
            v.put("segments",m.getSegments());
            v.put("notes",m.getNotes());
            v.put("target",m.getTarget());
            v.put("url",m.getUrl());
            v.put("documentId",m.getDocumentId());
            v.put("startedAt",m.getStartedAt());
            v.put("endedAt",m.getEndedAt());
            v.put("retentionUntil",m.getRetentionUntil());
            v.put("folders",provider.folders(m));
            var a = audio.get(m.getId());
            if (a!=null && "READY".equals(a.getStatus())) v.put("artifactId",a.getId().toString());
            return v;
        }).toList();
    }

    /** 只为已确认且绑定当前连接的命令签发临时分片地址。 */
    public Map<String,Object> upload(String session, Map<String,String> b) throws Exception {
        var d = devices.findLockedById(Long.valueOf(b.get("deviceId"))).orElseThrow();
        if (session.isBlank() || !session.equals(d.getSessionId()) || d.isRevoked() || !clock.instant().isBefore(d.getExpiresAt()))
            throw new TaskConflict();
        var c = commands.findLockedByOwnerIdAndId(d.getOwnerId(),Long.valueOf(b.get("commandId"))).orElseThrow();
        if (!"record".equals(c.getKind()) || !session.equals(c.getConnection()) || !c.getDeviceId().equals(d.getId())
                || !c.getFence().toString().equals(b.get("fenceToken")) || !c.getPayload().get("recordingId").equals(b.get("recordingId")))
            throw new TaskConflict();
        var m = meetings.findLockedByOwnerIdAndId(d.getOwnerId(),Long.valueOf(b.get("recordingId"))).orElseThrow();
        var a = artifacts.findByOwnerIdAndMeetingId(d.getOwnerId(),m.getId()).orElse(null);
        if (!m.getRunId().equals(c.getRunId()) || !clock.instant().isBefore(m.getRetentionUntil())) throw new TaskConflict();
        if ("SUCCEEDED".equals(c.getState()) && a!=null && "READY".equals(a.getStatus()))
            return Map.of("artifactId",a.getId().toString());
        if (!gateway.allowed(c,d) || !Set.of("ACKED","RUNNING").contains(c.getState())) throw new TaskConflict();
        if ("abort".equals(b.get("action"))) {
            gateway.complete(c,"CANCELLED","CANCELLED");
            if (a!=null) a.setStatus("DELETED");
            return Map.of();
        }
        long size = Long.parseLong(b.get("size"));
        String sha = b.get("sha256");
        if (size<=44 || size>268435456 || sha==null || !sha.matches("[0-9a-f]{64}")) throw new IllegalArgumentException();
        if (a==null) {
            if (!"prepare".equals(b.get("action"))) throw new TaskConflict();
            m.setStartedAt(Instant.parse(b.get("start")));
            m.setEndedAt(Instant.parse(b.get("end")));
            if (m.getStartedAt().isAfter(m.getEndedAt())) throw new IllegalArgumentException();
            m.setPhase("UPLOADING");
            a = new ArtifactEntity();
            a.setOwnerId(m.getOwnerId());
            a.setMeetingId(m.getId());
            a.setStatus("UPLOADING");
            a.setSizeBytes(size);
            a.setSha256(sha);
            a.setMimeType("audio/wav");
            a.setObjectKey("audio/"+UUID.randomUUID()+".wav");
            a.setRetentionUntil(m.getRetentionUntil());
            a.setCleanupAt(c.getDeadline().plusSeconds(310));
            artifacts.save(a);
        }
        if (a.getSizeBytes()!=size || !sha.equals(a.getSha256()) || !"UPLOADING".equals(a.getStatus())) throw new TaskConflict();
        if ("prepare".equals(b.get("action")))
            return Map.of("partSize",AudioStorage.PART,"missing",storage.missing(a));
        if (!"complete".equals(b.get("action"))) throw new IllegalArgumentException();
        storage.assemble(a);
        if (!clock.instant().isBefore(c.getDeadline())) throw new TaskConflict();
        a.setStatus("READY");
        a.setCleanupAt(clock.instant().plusSeconds(310));
        var event = new OutboxEntity();
        event.setOwnerId(m.getOwnerId());
        event.setKind("ARTIFACT_READY");
        event.setCorrelation(a.getId().toString());
        outbox.save(event);
        gateway.complete(c,"SUCCEEDED",a.getId().toString());
        return Map.of("artifactId",a.getId().toString());
    }

    /** 重新送审会先使旧运行失效，已有外部副作用时禁止重发。 */
    public Map<String,Object> action(long id, String action, Map<String,String> b) throws Exception {
        var m = meetings.findLockedByOwnerIdAndId(owners.currentId(),id).orElseThrow();
        if (!clock.instant().isBefore(m.getRetentionUntil()) || "DELETED".equals(m.getPhase())) throw new TaskConflict();
        switch (action) {
            case "download" -> {
                var a = artifacts.findByOwnerIdAndMeetingId(m.getOwnerId(),id).orElseThrow();
                if (!"READY".equals(a.getStatus())) throw new TaskConflict();
                return Map.of("url",storage.download(a));
            }
            case "retry" -> {
                if (!Set.of("ASR_FAILED","NOTES_FAILED").contains(m.getPhase())) throw new TaskConflict();
                m.setPhase(m.getPhase().split("_")[0]);
                m.setDueAt(clock.instant());
            }
            case "cancel","delete" -> {
                if (Set.of("PUBLISHING","UNKNOWN_EFFECT").contains(m.getPhase())) throw new TaskConflict();
                control.cancel(m.getOwnerId(),m.getRunId());
                if (m.getPublicationId()!=null) control.cancel(m.getOwnerId(),m.getPublicationId());
                if ("delete".equals(action)) m.setRetentionUntil(clock.instant());
                else if (!"PUBLISHED".equals(m.getPhase())) m.setPhase("CANCELLED");
            }
            case "submit" -> {
                var snapshot = tasks.findByOwnerIdAndId(m.getOwnerId(),m.getTaskId()).orElseThrow().getPolicySnapshot();
                if (!provider.version(m.isLive()).equals(snapshot.get("providerVersion"))) throw new TaskConflict();
                if (!Set.of("REVIEW","PENDING").contains(m.getPhase()) || !provider.folders(m).contains(b.get("target")))
                    throw new TaskConflict();
                if ("PENDING".equals(m.getPhase())) control.cancel(m.getOwnerId(),m.getPublicationId());
                provider.validate(b.get("notes"),m.getSegments());
                m.setNotes(b.get("notes"));
                m.setTarget(b.get("target"));
                m.setPhase("PENDING");
                var g = new PermissionGrantEntity();
                g.setOwnerId(m.getOwnerId());
                g.setResourceId(id);
                g.setScope(MeetingPublication.SCOPE);
                g.setOrigin(m.getTarget());
                g.setDataScope("minutes");
                g.setExpiresAt(clock.instant().plusSeconds(900));
                g.setMaxCalls(1);
                grants.save(g);
                var run = launch(m,Map.of("target",m.getTarget(),"grantId",g.getId().toString(),
                        "mode",m.isLive() ? "LIVE" : "MOCK"),true);
                return Map.of("runId",run.getId().toString());
            }
            case "confirm" -> {
                if (!"UNKNOWN_EFFECT".equals(m.getPhase()) || !b.get("documentId").matches("[a-zA-Z0-9]{5,80}"))
                    throw new TaskConflict();
                provider.confirm(m,b.get("documentId"));
                capabilities.settleMinutes(m.getOwnerId(),m.getBusinessKey(),m.getPhase(),m.getDocumentId());
                gateway.finish(m.getOwnerId(),m.getPublicationId(),"SUCCEEDED",m.getUrl());
            }
            default -> throw new IllegalArgumentException();
        }
        return Map.of();
    }
}
