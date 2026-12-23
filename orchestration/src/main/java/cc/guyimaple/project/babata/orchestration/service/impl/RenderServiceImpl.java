package cc.guyimaple.project.babata.orchestration.service.impl;

import cc.guyimaple.project.babata.domain.task.service.RenderService;
import cc.guyimaple.project.babata.security.service.OwnerContext;
import cc.guyimaple.project.babata.task.domain.entity.TaskStepEntity;
import cc.guyimaple.project.babata.task.domain.repository.*;
import cc.guyimaple.project.babata.task.service.impl.ExecutionJournalImpl;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import static cc.guyimaple.project.babata.domain.task.ExecutionState.*;
import static cc.guyimaple.project.babata.orchestration.PlanCompiler.FILES;

/** 用共享私有目录的原子清单衔接独立创作进程，数据库只保留作业与资产引用。 */
@Service
@RequiredArgsConstructor
public class RenderServiceImpl implements RenderService {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final TaskRunRepository runs;
    private final TaskStepRepository steps;
    private final CheckpointRepository checkpoints;
    private final OwnerContext owners;
    @Value("${babata.creative.directory:}")
    private String directory;

    /** 先锁运行再锁步骤，取消或超时后不再接收迟到结果。 */
    @Override
    @Transactional
    public boolean poll() {
        var step = steps.nextRender(FILES.keySet()).orElse(null);
        if (step == null) return false;
        var run = runs.findByOwnerIdAndId(step.getOwnerId(),step.getRunId()).orElseThrow();
        try {
            if (directory.isBlank() || Instant.now().isAfter(run.getDeadline())) throw new IOException();
            var folder = folder(step);
            Files.createDirectories(folder);
            var request = folder.resolve("request.json");
            if (!Files.exists(request)) {
                // 首次投递只允许读取本账户已经确认的图片，不接收任意路径或 URL。
                var input = new HashMap<String,Object>(step.getInput());
                if (!step.getExecutorRef().equals("comfy.image@1")) {
                    var source = asset(run.getOwnerId(),Long.parseLong((String)input.get("text")));
                    if (!source.getExecutorRef().equals("comfy.image@1")) throw new IOException();
                    input.put("source",source.getInput().get("jobId"));
                }
                input.put("template",step.getExecutorRef());
                input.put("deadline",run.getDeadline().getEpochSecond());
                Files.writeString(folder.resolve("request.tmp"),JSON.writeValueAsString(input));
                Files.move(folder.resolve("request.tmp"),request,StandardCopyOption.ATOMIC_MOVE);
            }
            var result = folder.resolve("result.json");
            if (!Files.exists(result)) {
                step.setDueAt(Instant.now().plusSeconds(1));
                return true;
            }
            if (Files.size(result)>8192) throw new IOException();
            var manifest = JSON.readTree(Files.readString(result));
            var output = folder.resolve(FILES.get(step.getExecutorRef()));
            // 对外只暴露可识别的质检错误，不回传进程日志和本地路径。
            var reason = manifest.path("failure").asString("");
            if (!manifest.path("ok").asBoolean(false) && Set.of("UV_OR_COLOR_LOSS","MESH_QA_FAILED").contains(reason)) {
                step.setReason(reason);
                throw new IOException();
            }
            if (!manifest.path("ok").asBoolean(false) || Files.size(output)<=0 || Files.size(output)>67108864
                    || Files.size(folder.resolve("qa.json"))<=0 || Files.size(folder.resolve("qa.json"))>65536)
                throw new IOException();
            // 对照原子清单核验实际内容，拒绝截断文件及错误关联的 QA。
            var qa = JSON.readTree(Files.readString(folder.resolve("qa.json")));
            String digest = checksum(output);
            if (!digest.equals(manifest.path("sha256").asString("")) || !digest.equals(qa.path("sha256").asString(""))
                    || Files.size(output)!=qa.path("bytes").asLong(-1)) throw new IOException();
            String id = step.getId().toString();
            step.setStatus(QUEUED);
            step.setStatus(RUNNING);
            step.setStatus(SUCCEEDED);
            step.setOutput(Map.of("text",id,"artifactId",id,"sha256",digest));
        } catch (IOException | IllegalArgumentException | NoSuchElementException | tools.jackson.core.JacksonException failure) {
            step.setStatus(FAILED);
            if (step.getReason()==null) step.setReason("RENDER_FAILED");
        }
        if (run.getState()==WAITING_EVENT) run.setState(QUEUED);
        run.setGraphReady(true);
        checkpoints.save(ExecutionJournalImpl.snapshot(run,step));
        return true;
    }

    private String checksum(Path file) throws IOException {
        try (var stream = Files.newInputStream(file,LinkOption.NOFOLLOW_LINKS)) {
            var digest = java.security.MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[65536];
            for (int n; (n=stream.read(buffer))!=-1;) digest.update(buffer,0,n);
            return HexFormat.of().formatHex(digest.digest());
        } catch (java.security.NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    private Path folder(TaskStepEntity step) {
        return Path.of(directory,UUID.fromString((String)step.getInput().get("jobId")).toString());
    }

    private TaskStepEntity asset(long owner,long id) {
        return steps.findByOwnerIdAndId(owner,id).filter(s -> s.getStatus()==SUCCEEDED
                && FILES.containsKey(s.getExecutorRef()) && s.getOutput().containsKey("artifactId")).orElseThrow();
    }

    /** 下载路径只从服务端模板映射取值，报告与主资产执行同一归属检查。 */
    @Override
    public Path download(long stepId,boolean report) {
        if (directory.isBlank()) throw new NoSuchElementException();
        var row = asset(owners.currentId(),stepId);
        var file = folder(row).resolve(report ? "qa.json" : FILES.get(row.getExecutorRef()));
        if (!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)) throw new NoSuchElementException();
        return file;
    }
}
