package cc.guyimaple.project.babata.orchestration.service.impl;

import cc.guyimaple.project.babata.orchestration.config.CreativeProperties;
import cc.guyimaple.project.babata.task.config.TaskProperties;
import cc.guyimaple.project.babata.capability.domain.dto.ProviderCall;
import cc.guyimaple.project.babata.task.domain.entity.CheckpointEntity;
import cc.guyimaple.project.babata.task.domain.entity.TaskStepEntity;
import cc.guyimaple.project.babata.orchestration.planner.PlanAdapter;
import cc.guyimaple.project.babata.capability.provider.FileJobProvider;
import cc.guyimaple.project.babata.task.domain.repository.CheckpointRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskRunRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskStepRepository;
import cc.guyimaple.project.babata.security.service.OwnerContext;
import cc.guyimaple.project.babata.task.service.RenderService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import static cc.guyimaple.project.babata.task.domain.enums.ExecutionState.*;

/** 兼容旧版异步作业，负责账户归属和状态同步，文件处理由独立提供方完成。 */
@Service
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="babata.creative.directory")
@RequiredArgsConstructor
public class RenderServiceImpl implements RenderService {
    private final List<PlanAdapter> adapters;

    private Map<String,Map<String,String>> files() {
        return adapters.stream().flatMap(a -> a.contracts().entrySet().stream())
                .filter(e -> e.getValue().containsKey("file"))
                .collect(java.util.stream.Collectors.toMap(Map.Entry::getKey,Map.Entry::getValue));
    }

    /** 只在显式启用文件队列时轮询。 */
    @org.springframework.scheduling.annotation.Scheduled(fixedDelayString = "#{@taskProperties.pollMs}")
    @Transactional
    public void tick() {
        if (tasks.isEnabled() && !creative.getDirectory().isBlank()) poll();
    }

    private final TaskProperties tasks;
    private final TaskRunRepository runs;
    private final TaskStepRepository steps;
    private final CheckpointRepository checkpoints;
    private final OwnerContext owners;
    private final CreativeProperties creative;

    /** 先锁运行再锁步骤，取消或超时后不再接收迟到结果。 */
    @Override
    @Transactional
    public boolean poll() {
        var contracts = files();
        if (contracts.isEmpty()) return false;
        var step = steps.nextRender(contracts.keySet()).orElse(null);
        if (step == null) return false;
        var run = runs.findByOwnerIdAndId(step.getOwnerId(),step.getRunId()).orElseThrow();
        try {
            if (creative.getDirectory().isBlank() || Instant.now().isAfter(run.getDeadline())) throw new IOException();
            var contract = contracts.get(step.getExecutorRef());
            var input = new HashMap<>(step.getInput());
            var media = contract.get("consumes");
            if (media!=null) {
                // 只能使用由同一账户成功交付、媒体类型匹配的资产。
                var source = asset(run.getOwnerId(),Long.parseLong((String)input.get("text")));
                if (!media.equals(contracts.get(source.getExecutorRef()).get("produces"))) throw new IOException();
                input.put("source",source.getInput().get("jobId"));
            }
            var call = new ProviderCall(run.getOwnerId(),step.getExecutorRef(),(String)input.get("jobId"),run.getDeadline());
            var receipt = new FileJobProvider(Path.of(creative.getDirectory()),contract).poll(call,input);
            if ("ACCEPTED".equals(receipt.status())) {
                step.setDueAt(Instant.now().plusSeconds(1));
                return true;
            }
            if (!"SUCCEEDED".equals(receipt.status())) throw new IOException();
            var id = step.getId().toString();
            var digest = receipt.output().at("/assets/0/sha256").asString();
            step.setStatus(QUEUED);
            step.setStatus(RUNNING);
            step.setStatus(SUCCEEDED);
            // 从已校验的回执保留交付信息，前端无需根据执行器推断文件类型。
            step.setOutput(Map.of("text",id,"artifactId",id,"sha256",digest,
                    "mediaType",contract.get("produces"),"bytes",receipt.output().at("/assets/0/bytes").asLong()));
        } catch (IOException | IllegalArgumentException | NoSuchElementException | tools.jackson.core.JacksonException failure) {
            step.setStatus(FAILED);
            if (step.getReason()==null) step.setReason("RENDER_FAILED");
        }
        if (run.getState()==WAITING_EVENT) run.setState(QUEUED);
        run.setGraphReady(true);
        checkpoints.save(CheckpointEntity.snapshot(run,step));
        return true;
    }

    private TaskStepEntity asset(long owner,long id) {
        return steps.findByOwnerIdAndId(owner,id).filter(s -> s.getStatus()==SUCCEEDED
                && files().containsKey(s.getExecutorRef()) && s.getOutput().containsKey("artifactId")).orElseThrow();
    }

    /** 下载路径只从服务端模板映射取值，报告与主资产执行同一归属检查。 */
    @Override
    public Path download(long stepId,boolean report) {
        if (creative.getDirectory().isBlank()) throw new NoSuchElementException();
        var row = asset(owners.currentId(),stepId);
        var file = new FileJobProvider(Path.of(creative.getDirectory()),files().get(row.getExecutorRef()))
                .asset((String)row.getInput().get("jobId"),report);
        if (!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)) throw new NoSuchElementException();
        return file;
    }
}
